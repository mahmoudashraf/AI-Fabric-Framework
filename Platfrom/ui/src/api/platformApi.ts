import { parseExactJson, stringifyExactJson } from '../lib/losslessJson'
import type { DeploymentPolicy } from '../developer/deploymentPolicy'

export type CustomerAuthConfig = {
  enabled: boolean
  projectUrl: string | null
  publicKey: string | null
  deskClients: Array<{ clientId: string; redirectUris: string[] }>
  deskSignInUrl?: string | null
}

export type InstallationSummary = {
  mode: 'SAAS' | 'SELF_HOSTED'
  customerIdentityProvider: 'SUPABASE' | 'LOCAL'
  setupRequired: boolean
  engage?: { baseDomain: string }
}

export type DeploymentTemplateSummary = {
  id: string
  name: string
  description: string
  llmProvider: string
  embeddingProvider: string
  vectorStrategy: string
  runtimeProfile: string
  connectorProfile: string
  managedVectorProvisioningDefault: boolean
  managedVectorProvisioningMode: string
  managedVectorProvisioningSummary: string
}

export type DeploymentCuratedModuleSummary = {
  id: string
  name: string
  description: string
  runtimeCuratedPack: string | null
  promptPresetId: string
}

export type DeploymentBehaviorSummary = {
  code: 'CONVERSATIONAL' | 'AGENTIC_SPECIALIST_TEAM' | 'SMART_BRAIN' | string
  name: string
  description: string
  schemaVersion: string
  contractVersion: number
  maturity: string
  authoringEnabled: boolean
  releaseRequiresCapabilityManifest: boolean
  availabilityMessage: string
  activationSources: string[]
  channelBindings: string[]
  allowedExecutionExtensions: string[]
  requiredRuntimeCapabilities: string[]
  requiredRuntimeEndpointClasses: string[]
  requiredRuntimeMigrationIds: string[]
  baselineVerificationPackIds: string[]
  requiredSpecialistBundles: DeploymentSpecialistBundleSummary[]
  defaultConfig: unknown
}

export type DeploymentBehaviorReadinessHostedProof = {
  environment: string
  deploymentId?: string | null
  deploymentVersionId?: string | null
  releaseId?: string | null
  verificationRunId?: string | null
  targetProfileId?: string | null
  sourceArtifactId?: string | null
  releaseStatus: string
  verificationStatus: string
  behaviorProofs?: Array<{
    verificationPackId: string
    status: string
    evidenceRef?: string | null
    passedChecks: string[]
  }>
  verifiedAt: string
  expiresAt: string
}

export type DeploymentBehaviorReadinessEvidence = {
  area: string
  status: string
  evidenceRef?: string | null
  summary: string
}

export type DeploymentBehaviorReadinessSummary = {
  id: string
  schemaVersion: string
  behaviorType: string
  templatePluginId: string
  templatePluginVersionId: string
  templatePluginVersion: string
  compositionHash: string
  materialHash: string
  frameworkVersion: string
  sourceArtifactId: string | null
  sourceCommit: string | null
  imageDigest: string | null
  sourceCapabilityManifestHash: string | null
  verificationPackIds: string[]
  maturity: string
  effectiveMaturity: string
  status: string
  expired: boolean
  hostedProofs: DeploymentBehaviorReadinessHostedProof[]
  approvalEvidence: DeploymentBehaviorReadinessEvidence[]
  deploymentId: string | null
  deploymentVersionId: string | null
  releaseId: string | null
  evaluatedAt: string
  expiresAt: string
  approvedByActorId: string | null
  approvedAt: string | null
  approvalNote: string | null
  createdAt: string
  updatedAt: string
}

export type DeploymentSpecialistBundleSummary = {
  bundleId: string
  contractVersion: string
  contentHash: string
  behaviorTypes: string[]
  specialistRefs: string[]
  chainRefs: string[]
  resourceLocations: string[]
}

export type DeploymentExecutionExtensionSummary = {
  code: string
  name: string
  description: string
  maturity: string
  availabilityMessage: string
  compatibleBehaviorTypes: string[]
  requiredRuntimeCapabilities: string[]
  requiredRuntimeEndpointClasses: string[]
  requiredRuntimeMigrationIds: string[]
  verificationPackIds: string[]
}

export type DeploymentHumanReviewTask = {
  taskId: string
  policyId: { name: string; version: string }
  type: string
  title: string
  summary: string
  allowedDecisions: string[]
  status: string
  createdAt: string
  expiresAt: string
  version: number
}

export type DeploymentHumanReviewTaskDetail = {
  task: DeploymentHumanReviewTask
  requestedInformation: unknown | null
  suppliedInformation: unknown | null
  message: string | null
  outcome: {
    actionName: string
    message: string
    data: Record<string, unknown>
  } | null
  successorTaskId: string | null
  failureReason: string | null
}

export type DeploymentHumanReviewDecisionResult = {
  task: DeploymentHumanReviewTask | null
  outcome: DeploymentHumanReviewTaskDetail['outcome']
  successorTaskId: string | null
  failure: {
    reason: string
    publicMessage: string
    retryable: boolean
  } | null
}

export type DeploymentAgenticExecution = {
  executionId: string
  idempotencyKey?: string
  chain: string
  status: string
  replayed: boolean
  durable: boolean
  message: string | null
  failure: { reason: string; message: string; retryable: boolean } | null
  results: Array<{
    specialist: string
    summary: string
    facts: Record<string, string>
    evidenceReferenceIds: string[]
  }>
  steps: Array<{
    decisionIndex: number
    directiveType: string
    reason: string
    workers: Array<{
      specialist: string
      relationship: string
      status: string
      evidenceReferenceIds: string[]
      failureReason: string | null
    }>
    startedAt: string | null
    completedAt: string | null
  }>
  submittedAt: string | null
  startedAt: string | null
  updatedAt: string | null
  completedAt: string | null
  deadline: string | null
}

export type DeploymentSmartBrainOperation = {
  operationId: string
  triggerCode: string
  cloudEventId: string
  cloudEventType: string
  status: string
  operationUrl: string
  result: unknown
  failure: { code: string; message: string } | null
  createdAt: string
  updatedAt: string
  completedAt: string | null
  expiresAt: string
  replayed: boolean
}

export type DeploymentSourceSummary = {
  repository: string
  branch: string
  repositoryOverride: string | null
  branchOverride: string | null
  overrideActive: boolean
}

export type DeploymentTenantBindingSummary = {
  customerId: string | null
  customerName: string
  customerSlug: string | null
  customerStatus: string
  customerPlatformManaged: boolean
  tenantId: string | null
  tenantName: string
  tenantSlug: string | null
  tenantStatus: string
  tenantPlatformManaged: boolean
  mutable: boolean
  publishedVersionCount: number
  releaseCount: number
  bindingChangeStatus: string
  bindingChangeMessage: string
}

export type DeploymentSummary = {
  deploymentPolicy?: DeploymentPolicy
  id: string
  name: string
  environment: string
  templateId: string
  behaviorType: string
  binding: DeploymentTenantBindingSummary | null
  source: DeploymentSourceSummary
  status: string
  activeVersion: string
  runtimeBaseUrl: string | null
  connectorProvisioned: boolean
  approvalRequiredForApply: boolean
  approvalRequiredForDelete: boolean
  createdAt: string
}

export type DeploymentBundleExportMode = 'CONFIG_ONLY' | 'SEALED_BACKUP'
export type DeploymentBundleImportMode = 'CONFIG_ONLY_CLONE' | 'SEALED_CLONE' | 'RESTORE_IN_PLACE'
export type DeploymentBundleSecretClassification =
  | 'SEALED_EXPORTABLE'
  | 'REGENERATE_RECOMMENDED'
  | 'FORBIDDEN'
  | 'ENVIRONMENT_BOUND'
  | 'MISSING_REFERENCE'

export type DeploymentBundleSecretInventoryItem = {
  secretName: string
  classification: DeploymentBundleSecretClassification
  valuePresent: boolean
  valueIncluded: boolean
  restorePolicy: string
  sources: string[]
}

export type DeploymentBundleSecretSummary = {
  includedValues: number
  sealedEligible: number
  regenerateRecommended: number
  forbidden: number
  environmentBound: number
  missingReference: number
  items: DeploymentBundleSecretInventoryItem[]
}

export type DeploymentBundleExternalIntegrationImpact = {
  requiresCustomerEnvChange: boolean
  changedValues: string[]
  reason: string
}

export type DeploymentBundleExportPreviewSummary = {
  deploymentId: string
  exportMode: DeploymentBundleExportMode
  includedSections: string[]
  secretSummary: DeploymentBundleSecretSummary
  externalIntegrationImpact: DeploymentBundleExternalIntegrationImpact
  warnings: string[]
}

export type DeploymentBundleExportSummary = {
  exportId: string
  bundleId: string
  exportMode: DeploymentBundleExportMode
  status: string
  bundleHash: string
  manifestHash: string
  secretEnvelopeHash: string | null
  secretSummary: DeploymentBundleSecretSummary
  bundle: unknown
  createdAt: string
}

export type DeploymentBundleImportPreviewSummary = {
  schemaValid: boolean
  integrityValid: boolean
  secretsReadable: boolean
  importMode: DeploymentBundleImportMode
  sourceDeploymentId: string
  targetDeploymentId: string | null
  newDeploymentName: string
  externalIntegrationImpact: DeploymentBundleExternalIntegrationImpact
  blockingIssues: string[]
  warnings: string[]
  requiredSecretActions: string[]
}

export type DeploymentBundleImportExecutionSummary = {
  importId: string
  status: string
  importMode: DeploymentBundleImportMode
  deploymentId: string
  draftId: string
  externalIntegrationImpact: DeploymentBundleExternalIntegrationImpact
  requiredSecretActions: string[]
  nextSteps: string[]
  createdAt: string
}

export type DeploymentBundleExportRequest = {
  exportMode: DeploymentBundleExportMode
  reason?: string
  recipient?: {
    type: 'OPERATOR_PUBLIC_KEY'
    publicKeyPem: string
  }
  includeReleaseEvidence?: boolean
  includeProviderMappings?: boolean
}

export type DeploymentBundleImportRequest = {
  bundle: unknown
  importMode: DeploymentBundleImportMode
  targetDeploymentId?: string
  newDeploymentName?: string
  targetEnvironment?: string
  targetCustomerId?: string
  targetTenantId?: string
  privateKeyPem?: string
  reason?: string
}

export type DeleteDeploymentRequest = {
  hardDelete?: boolean
  approvalId?: string
  reason?: string
}

export type ThinkerDeploymentControlSummary = {
  deploymentId: string
  thinkerEnabled: boolean
  resolverPreviewEnabled: boolean
  governedExecutionEnabled: boolean
  disabledActionFamilies: string[]
  updatedAt: string | null
  updatedBy: string | null
}

export type ThinkerIssueOutcome = 'RESOLVED' | 'INSUFFICIENT_EVIDENCE' | 'WRITE_REQUIRED_ESCALATED' | 'BLOCKED'
export type ThinkerIssueCategory = 'GENERAL_DIAGNOSIS' | 'POLICY_LOOKUP' | 'AVAILABILITY_DIAGNOSIS' | 'PRODUCT_COMPARISON' | 'WRITE_REQUIRED_SUPPORT' | 'SECURITY_REVIEW'
export type ThinkerRiskClass = 'READ_ONLY' | 'LOW_WRITE_REQUESTED' | 'BLOCKED'
export type ThinkerDecisionReason = 'EVIDENCE_SUFFICIENT' | 'EVIDENCE_MISSING' | 'GOVERNED_WRITE_REQUIRED' | 'SECURITY_POLICY_DENIED' | 'ACTION_POLICY_DENIED' | 'MODEL_CLARIFICATION_REQUIRED' | 'RUNTIME_FAILURE' | 'CROSS_TENANT_BOUNDARY_DENIED'

export type ThinkerSemanticDecisionInput = {
  outcome: ThinkerIssueOutcome
  issueCategory: ThinkerIssueCategory
  riskClass: ThinkerRiskClass
  reasonCode: ThinkerDecisionReason
}

export type ThinkerIssueSessionSummary = {
  id: string
  deploymentId: string | null
  tenantId: string | null
  customerId: string | null
  storeId: string | null
  shopDomain: string | null
  consumerId: string | null
  userSubject: string | null
  channel: string
  mode: string
  status: string
  issueCategory: string
  riskClass: string
  userQuestion: string
  userSafeAnswer: string | null
  sourceCitations: string[]
  terminalReason: string | null
  startedAt: string
  completedAt: string | null
  updatedAt: string
  evidenceCount: number
  recommendation: string | null
}

export type ThinkerEvidenceItemSummary = {
  id: string
  sessionId: string
  kind: string
  sourceKind: string
  sourceIdentifier: string
  freshness: string
  confidence: number
  redactionState: string
  summary: string
  safeSummary: string
  operatorRawReference: string | null
  capturedAt: string
}

export type ThinkerResolutionPlanSummary = {
  id: string
  sessionId: string
  issueSummary: string
  diagnosis: string
  optionsConsidered: string[]
  recommendedNextStep: string
  recommendation: string
  userExplanation: string
  escalationTarget: string | null
  evidenceItemIds: string[]
  createdAt: string
}

export type ThinkerSessionAuditSummary = {
  id: string
  sessionId: string
  eventType: string
  actorId: string
  actorRole: string
  details: unknown
  createdAt: string
}

export type ResolverPolicyDecisionSummary = {
  id: string
  proposalId: string
  outcome: string
  riskLevel: string
  requiredScopes: string[]
  missingScopes: string[]
  tierRequirement: string
  actorRequirement: string
  dryRunRequired: boolean
  confirmationRequired: boolean
  approvalRequired: boolean
  confirmationPreview: string | null
  operatorReason: string
  userReason: string
  decidedAt: string
}

export type ResolverDryRunSummary = {
  id: string
  proposalId: string
  targetAction: string
  validatedParameters: unknown
  expectedStateTransition: string
  expectedSideEffects: string[]
  warnings: string[]
  unsupportedFields: string[]
  idempotencyPosture: string
  rollbackPosture: string
  evidenceFreshness: string
  productBoundary: string
  status: string
  createdAt: string
}

export type ResolverExecutionSummary = {
  id: string
  proposalId: string
  dryRunId: string | null
  idempotencyKey: string
  actionFamily: string
  status: string
  productBoundary: string
  executionResult: unknown
  verificationStatus: string
  recoveryGuidance: string | null
  createdAt: string
  completedAt: string | null
}

export type ResolverIntentProposalSummary = {
  id: string
  sessionId: string
  actionId: string
  actionFamily: string
  targetDomain: string
  productBoundary: string
  actorContext: string
  tenantId: string | null
  storeId: string | null
  deploymentId: string | null
  redactedParameters: unknown
  operatorParameters: unknown
  sourceEvidenceItemIds: string[]
  proposalText: string
  normalizedIntent: unknown
  status: string
  createdAt: string
  updatedAt: string
  latestPolicyDecision: ResolverPolicyDecisionSummary | null
  latestDryRun: ResolverDryRunSummary | null
  executions: ResolverExecutionSummary[]
}

export type ThinkerIssueSessionDetail = {
  session: ThinkerIssueSessionSummary
  evidence: ThinkerEvidenceItemSummary[]
  plan: ThinkerResolutionPlanSummary | null
  auditEvents: ThinkerSessionAuditSummary[]
  resolverProposals: ResolverIntentProposalSummary[]
}

export type ThinkerReadinessSummary = {
  status: string
  decision: string
  generatedAt: string
  passed: number
  failed: number
  scenarios: Array<{ key: string; label: string; status: string; evidence: string }>
  blockers: string[]
}

export type DeploymentDeletionStatusSummary = {
  operationId: string
  status: string
  message: string
  requestedAt: string | null
  failureMessage: string | null
}

export type DeploymentDeletionOperationSummary = {
  id: string
  deploymentId: string
  deploymentName: string
  environmentName: string
  customerId: string | null
  tenantId: string | null
  status: string
  statusMessage: string
  hardDelete: boolean
  approvalId: string | null
  requestReason: string | null
  requestedByActorId: string
  requestedByRole: string
  requestDetails: unknown
  resultDetails: unknown
  errorMessage: string | null
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  updatedAt: string
}

export type DeploymentLifecycleSnapshotSummary = {
  releaseId: string
  versionId: string
  status: string
  provisioningStatus: string
  verificationStatus: string
  currentStepKey: string | null
  currentStepDescription: string | null
  updatedAt: string
}

export type DeploymentVerificationSnapshotSummary = {
  verificationRunId: string
  status: string
  summaryMessage: string
  passedChecks: number
  warningChecks: number
  failedChecks: number
  skippedChecks: number
  completedAt: string | null
}

export type DeploymentOverviewSummary = {
  id: string
  name: string
  environment: string
  templateId: string
  behaviorType: string
  binding: DeploymentTenantBindingSummary | null
  source: DeploymentSourceSummary
  access: DeploymentWorkspaceAccessSummary
  status: string
  activeVersion: string | null
  healthStatus: string
  healthSummary: string
  runtimeBaseUrl: string | null
  connectorProvisioned: boolean
  approvalRequiredForApply: boolean
  approvalRequiredForDelete: boolean
  latestRelease: DeploymentLifecycleSnapshotSummary | null
  latestVerification: DeploymentVerificationSnapshotSummary | null
  deletion: DeploymentDeletionStatusSummary | null
  archivedAt: string | null
  createdAt: string
  updatedAt: string
}

export type DeploymentWorkspaceDraftSummary = {
  id: string
  revisionNumber: number
  status: string
  updatedAt: string
}

export type DeploymentWorkspaceLifecycleSummary = {
  savedDraftState: string
  liveState: string
  hasPublishedVersion: boolean
  hasLiveVersion: boolean
  savedDraftMatchesLatestPublished: boolean
  liveMatchesLatestPublished: boolean
  latestPublishedVersionId: string | null
  latestPublishedVersionLabel: string | null
  latestPublishedAt: string | null
  liveVersionId: string | null
  liveVersionLabel: string | null
  liveAppliedAt: string | null
  summaryMessage: string
}

export type DeploymentWorkspaceAccessSummary = {
  assignmentRole: string
  canOperate: boolean
  canEdit: boolean
  canAdmin: boolean
}

export type DeploymentAssignmentSummary = {
  id: string
  deploymentId: string
  userId: string
  userEmail: string
  userDisplayName: string
  platformRole: string
  assignmentRole: string
  createdAt: string
  updatedAt: string
}

export type DeploymentOperationApprovalSummary = {
  id: string
  deploymentId: string
  operationType: string
  targetVersionId: string | null
  targetVersionLabel: string | null
  status: string
  requestedByActorId: string
  requestedByDisplayName: string | null
  requestedReason: string
  approvedByActorId: string | null
  approvedByDisplayName: string | null
  resolutionNote: string | null
  createdAt: string
  updatedAt: string
  approvedAt: string | null
  rejectedAt: string | null
  expiresAt: string | null
  consumedAt: string | null
}

export type BulkDeploymentActionItemSummary = {
  deploymentId: string
  deploymentName: string
  action: string
  status: string
  message: string
}

export type BulkDeploymentActionResponse = {
  action: string
  requestedCount: number
  succeededCount: number
  failedCount: number
  results: BulkDeploymentActionItemSummary[]
}

export type DeploymentWorkspaceSummary = {
  deployment: DeploymentOverviewSummary
  template: DeploymentTemplateSummary
  access: DeploymentWorkspaceAccessSummary
  draft: DeploymentWorkspaceDraftSummary
  lifecycle: DeploymentWorkspaceLifecycleSummary
  latestVersion: DeploymentVersionSummary | null
  latestRelease: DeploymentReleaseSummary | null
  latestVerificationRun: DeploymentVerificationRunSummary | null
  versionCount: number
  releaseCount: number
  verificationRunCount: number
  documentKnowledgeConfigured: boolean
  documentKnowledgeLive: boolean
  externalIntegrationConfigured: boolean
  externalIntegrationLive: boolean
  conversationHandoverConfigured: boolean
  conversationHandoverLive: boolean
}

export type MarketplacePluginContributionSummary = {
  templateCuratedModuleId: string | null
  actionIds: string[]
  knowledgeSourceIds: string[]
  shellModuleIds: string[]
  shellCardIds: string[]
  automationWorkflowIds: string[]
  inferenceProfileIds: string[]
  inferenceEndpointProfileRefs: string[]
  inferenceManagedServiceRefs: string[]
  templateDeploymentBehaviorType: string | null
  templateDeploymentBehaviorContractVersion: number | null
  templateRequiredRuntimeCapabilityIds: string[]
  templateAllowedExecutionExtensions: string[]
  templateAllowedChannelBindings: string[]
  templateVerificationPackIds: string[]
  templateRequiredPluginRefs: string[]
  specialistContractVersion: string | null
  specialistCompatibleBehaviorTypes: string[]
  specialistBundleRefs: MarketplaceSpecialistBundleRefSummary[]
  specialistRequiredRuntimeCapabilityIds: string[]
  specialistRequiredMigrationIds: string[]
  specialistRequiredSecretNames: string[]
  specialistVerificationPackIds: string[]
  specialistUnsupportedClaims: string[]
  conversationChannel: MarketplaceConversationChannelContributionSummary | null
}

export type MarketplaceConversationChannelContributionSummary = {
  contractVersion: string
  bindingId: string
  adapterImplementationId: string
  adapterVersion: string
  compatibleBehaviorTypes: string[]
  capabilities: string[]
  providerBaseUrlField: string
  providerApiKeySecretRefField: string
  runtimeCallbackSigningSecretRefField: string
  providerWebhookSigningSecretRefField: string
  operatorConsoleUrlField: string
  requiredRuntimeCapabilityIds: string[]
  requiredMigrationIds: string[]
  verificationPackIds: string[]
  configuration: Record<string, unknown>
}

export type MarketplaceSpecialistBundleRefSummary = {
  bundleId: string
  contractVersion: string
  contentHash: string
  specialistRefs: string[]
  chainRefs: string[]
}

export type PlatformManagedInferenceEndpointSummary = {
  id: string
  profileRef: string
  serviceId: string | null
  endpointPurpose: string | null
  displayName: string
  providerType: string
  protocolType: string | null
  baseUrl: string | null
  deploymentName: string | null
  apiVersion: string | null
  secretName: string | null
  status: string
}

export type PlatformManagedInferenceServiceSummary = {
  id: string
  serviceRef: string
  displayName: string
  serviceKind: string
  deploymentMode: string
  providerType: string
  protocolType: string
  modelId: string | null
  environmentScope: string | null
  tierScope: string | null
  deploymentId: string | null
  railwayProjectId: string | null
  railwayEnvironmentId: string | null
  railwayServiceId: string | null
  desiredReplicas: number | null
  actualReplicas: number | null
  minReplicas: number | null
  maxReplicas: number | null
  autoscalingMode: string | null
  baseUrl: string | null
  privateNetworkUrl: string | null
  healthPath: string | null
  secretName: string | null
  status: string
  secretConfigured: boolean
  lastDeploymentId: string | null
  lastReconciledAt: string | null
  lastReconcileStatus: string | null
  lastReconcileMessage: string | null
  lastHealthyAt: string | null
  lastProbeAt: string | null
  lastSuccessfulProbeAt: string | null
  lastFailedProbeAt: string | null
  lastProbeStatus: string | null
  lastProbeMessage: string | null
  lastVerifiedOperation: string | null
  lastVerifiedAt: string | null
  lastVerifiedStatus: string | null
  lastVerifiedMessage: string | null
  driftStatus: string | null
  driftMessage: string | null
  dependentDeploymentsCount: number
  dependentActiveDeploymentsCount: number
  endpoints: PlatformManagedInferenceEndpointSummary[]
}

export type UpdatePlatformManagedInferenceServiceScaleRequest = {
  desiredReplicas: number
}

export type RotatePlatformManagedInferenceServiceSecretRequest = {
  value: string
}

export type PlatformManagedInferenceProbeSummary = {
  key: string
  label: string
  status: string
  endpoint: string | null
  method: string
  message: string
  checkedAt: string
}

export type PlatformManagedInferenceHealthSummary = {
  serviceRef: string
  status: string
  railwayLifecycleManaged: boolean
  secretConfigured: boolean
  driftStatus: string
  driftMessage: string
  lastHealthyAt: string | null
  lastProbeAt: string | null
  lastSuccessfulProbeAt: string | null
  lastFailedProbeAt: string | null
  lastProbeStatus: string | null
  lastProbeMessage: string | null
  healthProbe: PlatformManagedInferenceProbeSummary
  inferenceProbe: PlatformManagedInferenceProbeSummary
}

export type PlatformManagedInferenceDependentDeploymentSummary = {
  deploymentId: string
  deploymentName: string
  environmentName: string
  deploymentStatus: string
  activeVersionId: string | null
  currentDraftUsesService: boolean
  activeVersionUsesService: boolean
  runtimeActive: boolean
  usages: string[]
}

export type PlatformManagedProductServiceSummary = {
  id: string
  serviceRef: string
  displayName: string
  productFamily: string
  serviceKind: string
  deploymentMode: string
  tenantMode: string
  environmentScope: string | null
  deploymentId: string | null
  railwayProjectId: string | null
  railwayEnvironmentId: string | null
  railwayServiceId: string | null
  desiredReplicas: number | null
  actualReplicas: number | null
  minReplicas: number | null
  maxReplicas: number | null
  baseUrl: string | null
  privateNetworkUrl: string | null
  healthPath: string | null
  serviceRoot: string | null
  dockerfilePath: string | null
  secretName: string | null
  status: string
  secretConfigured: boolean
  lastDeploymentId: string | null
  lastReconciledAt: string | null
  lastReconcileStatus: string | null
  lastReconcileMessage: string | null
  lastHealthyAt: string | null
  lastProbeAt: string | null
  lastSuccessfulProbeAt: string | null
  lastFailedProbeAt: string | null
  lastProbeStatus: string | null
  lastProbeMessage: string | null
  lastVerifiedOperation: string | null
  lastVerifiedAt: string | null
  lastVerifiedStatus: string | null
  lastVerifiedMessage: string | null
  driftStatus: string | null
  driftMessage: string | null
  dependentStoresCount: number
  activeDependentStoresCount: number
  imageRepository: string | null
  imageTag: string | null
  imageDigest: string | null
  sourceCommit: string | null
  shopifyBillingConfig: PlatformManagedProductServiceShopifyBillingConfig | null
}

export type PlatformManagedProductServiceShopifyBillingConfig = {
  mode: string
  starterEnabled: boolean
  starterPlanName: string
  starterPlanHandle: string
  starterAmount: string
  starterCurrencyCode: string
  starterInterval: string
  starterTrialDays: number
  starterTest: boolean
  eliteEnabled: boolean
  elitePlanName: string
  elitePlanHandle: string
  eliteAmount: string
  eliteCurrencyCode: string
  eliteInterval: string
  eliteTrialDays: number
  eliteTest: boolean
}

export type PlatformManagedProductServiceProbeSummary = {
  status: string
  method: string
  endpoint: string | null
  statusCode: number
  message: string
  checkedAt: string
}

export type PlatformManagedProductServiceHealthSummary = {
  serviceRef: string
  status: string
  railwayLifecycleManaged: boolean
  secretConfigured: boolean
  driftStatus: string
  driftMessage: string
  lastHealthyAt: string | null
  lastProbeAt: string | null
  lastSuccessfulProbeAt: string | null
  lastFailedProbeAt: string | null
  lastProbeStatus: string | null
  lastProbeMessage: string | null
  healthProbe: PlatformManagedProductServiceProbeSummary
}

export type PlatformManagedProductServiceOverviewSummary = {
  serviceRef: string
  status: string
  summaryMessage: string
  appName: string | null
  productFamily: string | null
  serviceKind: string | null
  environmentScope: string | null
  platformBaseUrl: string | null
  publicBaseUrl: string | null
  adminApiKeyConfigured: boolean
  serverStartedAt: string | null
  installs: {
    totalCount: number
    installedCount: number
    uninstalledCount: number
    credentialReadyCount: number
    lastAuthenticatedAt: string | null
    lastUninstalledAt: string | null
  }
  stores: {
    platformAccessStatus: string
    platformAccessMessage: string
    totalCount: number
    readyForGoLiveCount: number
    storefrontReadyCount: number
    liveCount: number
    blockedCount: number
    lastWebhookAt: string | null
  }
  webhookSubscriptions: {
    status: string
    message: string
    webhookUri: string | null
    expectedCount: number
    expectedTopics: string[]
  }
  billing: PlatformManagedProductServiceBillingSummary | null
  usage: {
    generatedAt: string | null
    lastActivityAt: string | null
    activeShopsToday: number
    activeShopsLast7Days: number
    totalToday: number
    totalLast7Days: number
    todayBreakdown: Array<{
      eventType: string
      count: number
    }>
    last7DayBreakdown: Array<{
      eventType: string
      count: number
    }>
  } | null
  capabilities: string[]
  notYetImplemented: string[]
}

export type PlatformManagedProductServiceBillingSummary = {
  mode: string | null
  tierKey: string | null
  planName: string | null
  status: string | null
  merchantApprovalRequired: boolean
  launchBlocked: boolean
  paidTier: boolean
  actionCapable: boolean
  catalogProductCap: number | null
  syncCadence: string | null
  poweredByBadgeRequired: boolean
  chatFallbackEnabled: boolean
  requiresExplicitConfirmation: boolean
  auditTrailAvailable: boolean
  actionPackages: string[]
  allowedSurfaces: string[]
  availablePlans: Array<{
    tierKey: string | null
    planName: string | null
    amount: string | null
    currencyCode: string | null
    interval: string | null
    active: boolean
    commerciallyAvailable: boolean
    merchantApprovalSupported: boolean
    actionCapable: boolean
    catalogProductCap: number | null
    syncCadence: string | null
    poweredByBadgeRequired: boolean
    chatFallbackEnabled: boolean
    requiresExplicitConfirmation: boolean
    auditTrailAvailable: boolean
    actionPackages: string[]
    allowedSurfaces: string[]
    message: string | null
  }>
  message: string | null
}

export type PlatformManagedProductServiceStoreBillingSummary = PlatformManagedProductServiceBillingSummary & {
  shopDomain: string | null
}

export type PlatformManagedProductServiceRailwayDeploymentSummary = {
  id: string
  status: string | null
  url: string | null
  staticUrl: string | null
  createdAt: string | null
}

export type PlatformManagedProductServiceDeploymentHistorySummary = {
  serviceRef: string
  available: boolean
  message: string
  railwayProjectId: string | null
  railwayEnvironmentId: string | null
  railwayServiceId: string | null
  generatedAt: string
  deployments: PlatformManagedProductServiceRailwayDeploymentSummary[]
}

export type PlatformManagedProductServiceRailwayLogsSummary = {
  serviceRef: string
  source: string
  available: boolean
  message: string
  railwayProjectId: string | null
  railwayEnvironmentId: string | null
  railwayServiceId: string | null
  railwayDeploymentId: string | null
  requestedLimit: number
  filter: string | null
  startDate: string | null
  endDate: string | null
  queriedAt: string
  entries: RailwayLogEntrySummary[]
}

export type PlatformManagedProductServiceWebhookSubscriptionSummary = {
  shopDomain: string | null
  status: string
  message: string
  webhookUri: string | null
  expectedCount: number
  readyCount: number
  missingCount: number
  driftedCount: number
  checkedAt: string | null
  topics: Array<{
    topic: string | null
    expectedName: string | null
    status: string
    subscriptionId: string | null
    subscriptionName: string | null
    subscriptionUri: string | null
    message: string | null
  }>
}

export type CreatePlatformManagedProductServiceRequest = {
  serviceRef: string
  displayName: string
  productFamily: string
  serviceKind: string
  deploymentMode: string
  tenantMode: string
  environmentScope: string | null
  deploymentId: string | null
  desiredReplicas: number | null
  minReplicas: number | null
  maxReplicas: number | null
  baseUrl: string | null
  healthPath: string | null
  serviceRoot: string | null
  dockerfilePath: string | null
  secretName: string | null
  targetProfileId: string | null
  imageRepository: string | null
  imageTag: string | null
  imageDigest: string | null
  sourceCommit: string | null
  shopifyBillingConfig: PlatformManagedProductServiceShopifyBillingConfig | null
}

export type UpdatePlatformManagedProductServiceReleaseRequest = {
  imageRepository: string
  imageTag: string
  imageDigest: string
  sourceCommit: string
}

export type UpdatePlatformManagedProductServiceScaleRequest = {
  desiredReplicas: number
}

export type RotatePlatformManagedProductServiceSecretRequest = {
  value: string
}

export type ShopifyStoreSourcePreflightCategorySummary = {
  category: string
  enabled: boolean
  status: string
  itemCount: number
  message: string | null
}

export type ShopifyStoreSourcePreflightSummary = {
  overallStatus: string
  checkedAt: string | null
  categories: ShopifyStoreSourcePreflightCategorySummary[]
}

export type ShopifyStoreSyncSummary = {
  status: string
  checkedAt: string | null
  mode: string | null
  documentCount: number
  message: string | null
}

export type ShopifyStoreWidgetSummary = {
  status: string
  checkedAt: string | null
  channel: string | null
  message: string | null
  settings: {
    launcherLabel: string | null
    welcomeMessage: string | null
    shellModeProfile: string | null
    debugEnabled: boolean
    defaultConversationMode: string | null
    allowedConversationModes: string[]
    pageModeMappings: Record<string, string>
    enabledSurfaces: string[]
  } | null
}

export type ShopifyStoreCredentialSummary = {
  status: string
  accessTokenPresent: boolean
  refreshTokenPresent: boolean
  accessTokenSecretRef: string | null
  refreshTokenSecretRef: string | null
  checkedAt: string | null
  accessTokenExpiresAt: string | null
  refreshTokenExpiresAt: string | null
  scopesText: string | null
  expiring: boolean
}

export type ShopifyStoreWebhookSummary = {
  topic: string | null
  eventType: string | null
  sourceCategory: string | null
  receivedAt: string | null
  invalidateSync: boolean
  message: string | null
}

export type ShopifyStoreCapabilitySummary = {
  actionCount: number
  knowledgeSourceCount: number
  shellModuleCount: number
  marketplaceDatasetCount: number
  actionNames: string[]
  knowledgeSourceIds: string[]
  shellModuleIds: string[]
  marketplaceDatasetIds: string[]
}

export type ShopifyStoreLinkedCustomerSummary = {
  id: string
  name: string | null
  slug: string | null
  status: string | null
  platformManaged: boolean
  createdAt: string | null
  updatedAt: string | null
}

export type ShopifyStoreLinkedDeploymentSummary = {
  id: string
  name: string | null
  environment: string | null
  templateId: string | null
  status: string | null
  customerId: string | null
  tenantId: string | null
  activeVersionId: string | null
  runtimeBaseUrl: string | null
  connectorBaseUrl: string | null
  approvalRequiredForApply: boolean
  approvalRequiredForDelete: boolean
  createdAt: string | null
  updatedAt: string | null
}

export type ShopifyStoreLinkedConsumerSummary = {
  consumerId: string
  customerId: string | null
  displayName: string | null
  status: string | null
  boundDeploymentId: string | null
  boundDeploymentName: string | null
  boundDeploymentEnvironment: string | null
  boundDeploymentStatus: string | null
  lastBoundAt: string | null
  createdAt: string | null
  updatedAt: string | null
}

export type ShopifyStoreBindingInspectionSummary = {
  shopDomain: string
  productServiceRef: string
  customer: ShopifyStoreLinkedCustomerSummary | null
  deployment: ShopifyStoreLinkedDeploymentSummary | null
  consumer: ShopifyStoreLinkedConsumerSummary | null
  latestVersion: DeploymentVersionSummary | null
  latestRelease: DeploymentReleaseSummary | null
  warnings: string[]
}

export type ShopifyStoreCustomerAccountConfigSummary = {
  shopDomain: string
  storefrontDomain: string | null
  storefrontDomainConfigured: boolean
  effectiveStorefrontDomain: string
  source: string
  updatedAt: string | null
}

export type UpdateShopifyStoreCustomerAccountConfigRequest = {
  storefrontDomain: string | null
}

export type ShopifyStoreConnectionSummary = {
  id: string
  shopDomain: string
  displayName: string | null
  productServiceId: string
  productServiceRef: string
  productServiceDisplayName: string
  customerId: string | null
  customerName: string | null
  deploymentId: string | null
  deploymentName: string | null
  deploymentStatus: string | null
  consumerId: string | null
  consumerDisplayName: string | null
  installStatus: string
  syncStatus: string
  sourceReadinessStatus: string
  widgetStatus: string
  onboardingStatus: string
  productsEnabled: boolean
  collectionsEnabled: boolean
  pagesEnabled: boolean
  policiesEnabled: boolean
  articlesEnabled: boolean
  metaobjectsEnabled: boolean
  credentials: ShopifyStoreCredentialSummary | null
  sourcePreflight: ShopifyStoreSourcePreflightSummary | null
  syncDetail: ShopifyStoreSyncSummary | null
  webhookDetail: ShopifyStoreWebhookSummary | null
  widgetDetail: ShopifyStoreWidgetSummary | null
  capabilities: ShopifyStoreCapabilitySummary | null
  readiness: {
    overallStatus: string
    goLiveEligible: boolean
    storefrontReady: boolean
    goLiveBlockingReasons: string[]
    storefrontBlockingReasons: string[]
    nextActions: string[]
  } | null
  latestVersion: DeploymentVersionSummary | null
  latestRelease: DeploymentReleaseSummary | null
  lastSourcePreflightAt: string | null
  lastSyncAt: string | null
  lastWebhookAt: string | null
  createdAt: string
  updatedAt: string
}

export type ShopifyCompanionPackageProfileSummary = {
  profileKey: string
  packageKey: string
  tierKey: string
  runtimeProfileKey: string
  vectorProfileKey: string
  displayName: string
  description: string | null
  costPosture: string | null
  templatePluginId: string | null
  templatePluginVersion: string | null
  deploymentTemplateId: string | null
  inferencePluginId: string | null
  vectorStrategy: string | null
  vectorProvisioningMode: string | null
  vectorStoragePosture: string | null
  verificationPackId: string | null
  status: string
  detailsJson: string | null
  createdAt: string | null
  updatedAt: string | null
}

export type ShopifyCompanionPackageProfileChoiceSummary = {
  value: string
  label: string
  description: string | null
  source: string
  status: string | null
  recommended: boolean
  packageKeys: string[]
  tierKeys: string[]
  runtimeProfileKeys: string[]
  vectorProfileKeys: string[]
  vectorStrategies: string[]
  vectorProvisioningModes: string[]
  vectorStoragePostures: string[]
}

export type ShopifyCompanionPackageProfileBlueprintSummary = {
  key: string
  label: string
  description: string
  profileKey: string
  packageKey: string
  tierKey: string
  runtimeProfileKey: string
  vectorProfileKey: string
  displayName: string
  costPosture: string
  templatePluginId: string
  templatePluginVersion: string | null
  deploymentTemplateId: string
  inferencePluginId: string
  vectorStrategy: string
  vectorProvisioningMode: string
  vectorStoragePosture: string
  verificationPackId: string
}

export type ShopifyCompanionPackageProfileCompatibilityRuleSummary = {
  packageKey: string
  tierKey: string
  costPosture: string
  defaultProfileKey: string
  defaultRuntimeProfileKey: string
  defaultVectorProfileKey: string
  defaultInferencePluginId: string
  defaultVectorStrategy: string
  defaultVectorProvisioningMode: string
  defaultVectorStoragePosture: string
  defaultDeploymentTemplateId: string
  defaultVerificationPackId: string
  allowedRuntimeProfileKeys: string[]
  allowedVectorProfileKeys: string[]
  allowedInferencePluginIds: string[]
  allowedVectorStrategies: string[]
  allowedVectorProvisioningModes: string[]
  allowedVectorStoragePostures: string[]
  allowedDeploymentTemplateIds: string[]
  allowedVerificationPackIds: string[]
}

export type ShopifyCompanionPackageProfileOptionsSummary = {
  profileKeys: ShopifyCompanionPackageProfileChoiceSummary[]
  packages: ShopifyCompanionPackageProfileChoiceSummary[]
  tiers: ShopifyCompanionPackageProfileChoiceSummary[]
  statuses: ShopifyCompanionPackageProfileChoiceSummary[]
  costPostures: ShopifyCompanionPackageProfileChoiceSummary[]
  runtimeProfiles: ShopifyCompanionPackageProfileChoiceSummary[]
  vectorProfiles: ShopifyCompanionPackageProfileChoiceSummary[]
  templatePlugins: ShopifyCompanionPackageProfileChoiceSummary[]
  templateVersions: ShopifyCompanionPackageProfileChoiceSummary[]
  deploymentTemplates: ShopifyCompanionPackageProfileChoiceSummary[]
  inferencePlugins: ShopifyCompanionPackageProfileChoiceSummary[]
  vectorStrategies: ShopifyCompanionPackageProfileChoiceSummary[]
  vectorProvisioningModes: ShopifyCompanionPackageProfileChoiceSummary[]
  vectorStoragePostures: ShopifyCompanionPackageProfileChoiceSummary[]
  verificationPacks: ShopifyCompanionPackageProfileChoiceSummary[]
  profileBlueprints: ShopifyCompanionPackageProfileBlueprintSummary[]
  compatibilityRules: ShopifyCompanionPackageProfileCompatibilityRuleSummary[]
  generatedAt: string
}

export type UpsertShopifyCompanionPackageProfileRequest = {
  packageKey: string
  tierKey: string
  runtimeProfileKey: string
  vectorProfileKey: string
  displayName: string
  description?: string | null
  costPosture: string
  templatePluginId: string
  templatePluginVersion?: string | null
  deploymentTemplateId: string
  inferencePluginId: string
  vectorStrategy: string
  vectorProvisioningMode: string
  vectorStoragePosture: string
  verificationPackId: string
  status: string
  detailsJson?: string | null
  reason?: string | null
}

export type UpdateShopifyCompanionPackageProfileStatusRequest = {
  status: string
  reason?: string | null
}

export type ShopifyStoreProvisioningJobSummary = {
  id: string
  shopDomain: string
  storeConnectionId: string | null
  jobType: string
  status: string
  phase: string
  requestedPackageKey: string | null
  requestedTierKey: string | null
  requestedRuntimeProfileKey: string | null
  requestedVectorProfileKey: string | null
  previousPackageKey: string | null
  previousRuntimeProfileKey: string | null
  previousVectorProfileKey: string | null
  requestedTemplatePluginId: string | null
  requestedTemplatePluginVersion: string | null
  requestedPluginIds: string[]
  profileChangeStrategy: string | null
  vectorReindexRequired: boolean
  installIntentId: string | null
  attemptCount: number
  maxAttempts: number
  lastErrorCode: string | null
  lastErrorMessage: string | null
  bootstrapDeploymentId: string | null
  verificationRunId: string | null
  nextAction: string | null
  summaryMessage: string | null
  readyAt: string | null
  failedAt: string | null
  cancelledAt: string | null
  createdAt: string
  updatedAt: string
}

export type ShopifyStoreProvisioningStatusSummary = {
  shopDomain: string
  status: string
  phase: string
  nextAction: string | null
  summaryMessage: string | null
  effectiveProfile: ShopifyCompanionPackageProfileSummary | null
  latestJob: ShopifyStoreProvisioningJobSummary | null
  recentJobs: ShopifyStoreProvisioningJobSummary[]
}

export type CreateShopifyStoreProvisioningJobRequest = {
  jobType?: string | null
  requestedPackageKey?: string | null
  requestedTierKey?: string | null
  requestedRuntimeProfileKey?: string | null
  requestedVectorProfileKey?: string | null
  requestedTemplatePluginId?: string | null
  requestedTemplatePluginVersion?: string | null
  requestedPluginIds?: string[] | null
  installIntentId?: string | null
  reason?: string | null
  processImmediately?: boolean | null
}

export type MerchantPartnerAccessRequestSummary = {
  requestId: string
  implementationRequestId: string
  partnerAccountId: string
  partnerAccountName: string
  clientName: string
  contactEmail: string | null
  storeConnectionId: string | null
  assignmentId: string | null
  shopDomain: string
  requestedTier: string | null
  requestedSurfaces: string[]
  notes: string | null
  approvalCode: string
  approvalUrl: string
  status: string
  createdAt: string
  expiresAt: string
  approvedAt: string | null
  revokedAt: string | null
  updatedAt: string
}

export type MerchantPartnerAccessDecisionRequest = {
  approverName: string
  approverEmail?: string | null
  approvedScope?: string | null
  decisionReason?: string | null
}

export type MerchantPartnerAccessDecisionSummary = {
  requestId: string
  assignmentId: string | null
  shopDomain: string
  status: string
  decidedAt: string
}

export type PlatformPartnerMemberSummary = {
  id: string
  partnerAccountId: string
  partnerAccountName: string
  email: string
  emailVerified: boolean
  displayName: string | null
  avatarUrl: string | null
  role: string
  status: string
  privileges: string[]
  effectivePermissions: string[]
  lastLoginAt: string | null
  createdAt: string
  updatedAt: string
}

export type UpdatePartnerMemberPrivilegesRequest = {
  role?: string | null
  status?: string | null
  privileges?: string[] | null
}

export type ShopifyStoreGovernedActionAuditSummary = {
  id: string
  actionType: string
  actionPackage: string
  surfaceId: string
  pageType: string
  productHandle: string | null
  productTitle: string | null
  variantId: string | null
  requestedQuantity: number | null
  targetQuantity: number | null
  resultingQuantity: number | null
  confirmationRequired: boolean
  confirmationAccepted: boolean
  shopperSessionRef: string | null
  status: string
  message: string | null
  createdAt: string
  expiresAt: string | null
  completedAt: string | null
}

export type UpsertShopifyStoreConnectionRequest = {
  shopDomain: string
  displayName: string | null
  productServiceRef: string
  customerId: string | null
  deploymentId: string | null
  consumerId: string | null
  installStatus: string | null
  syncStatus: string | null
  sourceReadinessStatus: string | null
  widgetStatus: string | null
  onboardingStatus: string | null
  productsEnabled: boolean | null
  collectionsEnabled: boolean | null
  pagesEnabled: boolean | null
  policiesEnabled: boolean | null
  articlesEnabled: boolean | null
  metaobjectsEnabled: boolean | null
}

export type BootstrapShopifyStoreRequest = {
  customerName?: string | null
  deploymentName?: string | null
  environment?: string | null
  consumerId?: string | null
  templatePluginId?: string | null
  templatePluginVersion?: string | null
  pluginIds?: string[] | null
}

export type ShopifyStoreBootstrapSummary = {
  shopDomain: string
  customerId: string
  deploymentId: string
  consumerId: string
  createdCustomer: boolean
  createdDeployment: boolean
  createdConsumer: boolean
  installedPluginIds: string[]
  store: ShopifyStoreConnectionSummary
}

export type RecordShopifyStoreSourcePreflightRequest = {
  categories: ShopifyStoreSourcePreflightCategorySummary[]
}

export type ShopifyStoreVectorizationRunSummary = {
  id: string
  reason: string
  status: string
  requestedStatus: string
  entityScope: string[]
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  updatedAt: string
}

export type ShopifyStoreVectorizationSourcePolicySummary = {
  sourceCategory: string
  enabled: boolean
  manualIndexAllowed: boolean
  manualReindexAllowed: boolean
  autoIndexingEnabled: boolean
  createTriggerEnabled: boolean
  deleteTriggerEnabled: boolean
  updateTriggerMode: string
  selectedIndexedFields: string[]
  debounceWindowSeconds: number
  minimumRunIntervalSeconds: number
}

export type ShopifyStoreVectorizationPolicySummary = {
  policyVersion: number
  autoIndexingDefault: boolean
  sourcePolicies: ShopifyStoreVectorizationSourcePolicySummary[]
  updatedBy: string | null
  updatedAt: string | null
}

export type ShopifyStoreVectorizationIndexedFieldSummary = {
  fieldKey: string
  sourceCategory: string
  entityType: string
  sourceField: string
  label: string
  selectableForTriggerPolicy: boolean
}

export type ShopifyStoreVectorizationAutomationSummary = {
  autoIndexingHealthy: boolean
  queuedEvents: number
  leasedEvents: number
  dispatchedEvents: number
  skippedEvents: number
  failedEvents: number
  deadLetteredEvents: number
  lastAutoEventAt: string | null
  lastSuccessfulAutoIndexAt: string | null
  lastFailedAutoIndexAt: string | null
  lastAutoRunId: string | null
  degradedReasons: string[]
}

export type ShopifyStoreVectorizationEventSummary = {
  id: string
  sourceCategory: string
  entityType: string
  sourceObjectId: string | null
  shopifyTopic: string | null
  operation: string
  status: string
  triggerReason: string | null
  failureCode: string | null
  coalescedRunId: string | null
  shopifyWebhookId: string | null
  occurredAt: string
  queuedAt: string
  lastAttemptAt: string | null
  completedAt: string | null
  notes: string | null
}

export type ShopifyStoreVectorizationSummary = {
  shopDomain: string
  deploymentId: string | null
  bootstrapped: boolean
  selectedCategories: string[]
  selectedEntityTypes: string[]
  requiredPluginIds: string[]
  installedPluginIds: string[]
  missingPluginIds: string[]
  disabledPluginIds: string[]
  reconciliationRequired: boolean
  connectionConfigured: boolean
  sourceConnectionId: string | null
  sourceConnectionStatus: string | null
  sourceAdapterType: string | null
  planConfigured: boolean
  planId: string | null
  planStatus: string | null
  runnerConfigured: boolean
  runnerRegistrationId: string | null
  runnerRegistrationStatus: string | null
  deploymentApplyInProgress: boolean
  deploymentApplyStatus: string | null
  runnerMode: string | null
  syncState: string | null
  readyToRun: boolean
  blockingReasons: string[]
  lastRun: ShopifyStoreVectorizationRunSummary | null
  policy: ShopifyStoreVectorizationPolicySummary
  effectiveIndexedFields: ShopifyStoreVectorizationIndexedFieldSummary[]
  automation: ShopifyStoreVectorizationAutomationSummary
  recentEvents: ShopifyStoreVectorizationEventSummary[]
}

export type ShopifyStoreVectorizationSourcePolicyInput = {
  sourceCategory: string
  autoIndexingEnabled?: boolean
  createTriggerEnabled?: boolean
  deleteTriggerEnabled?: boolean
  updateTriggerMode?: string
  selectedIndexedFields?: string[]
  debounceWindowSeconds?: number
  minimumRunIntervalSeconds?: number
}

export type UpdateShopifyStoreVectorizationPolicyRequest = {
  policyVersion: number
  sourcePolicies: ShopifyStoreVectorizationSourcePolicyInput[]
}

export type ShopifyStoreVectorizationSelectedEntitiesRequest = {
  entityTypes: string[]
}

export type MarketplacePluginPricingSummary = {
  pricingModel: string
  amount: number | null
  currency: string | null
  billingInterval: string | null
  trialDays: number | null
  requiresEntitlement: boolean
}

export type MarketplacePluginSummary = {
  id: string
  slug: string
  displayName: string
  pluginType: string
  publisherSlug: string
  publisherDisplayName: string
  shortDescription: string
  status: string
  latestVersion: string | null
  pricing: MarketplacePluginPricingSummary
  categories: string[]
  contributions: MarketplacePluginContributionSummary | null
  updatedAt: string
  ownerCustomerId?: string | null
  visibility?: 'PUBLIC' | 'CUSTOMER_PRIVATE'
  catalogueFamily?: string | null
  catalogueAudience?: string | null
  adapterContract?: string | null
}

export type MarketplacePluginVersionSummary = {
  id: string
  pluginId: string
  version: string
  releaseChannel: string
  status: string
  manifest: unknown
  pricing: MarketplacePluginPricingSummary
  compatibility: {
    minPlatformVersion: string | null
    maxPlatformVersion: string | null
    requiredCapabilities: string[]
    supportedDeploymentTargets: string[]
    supportedAuthModes: string[]
    supportedProviderModes: string[]
  }
  installForm: Array<{
    id: string
    label: string
    type: string
    required: boolean
    description: string | null
    options: string[]
  }>
  permissions: {
    contributesTemplate: boolean
    contributesActions: boolean
    contributesKnowledgeSources: boolean
    contributesProviders: boolean
    contributesSpecialists: boolean
    contributesShellPresentation: boolean
    requiresExternalHttpExecution: boolean
    requiresSharedDatasetAccess: boolean
    requiresDeploymentSecrets: boolean
  }
  contributions: MarketplacePluginContributionSummary
  recommendedPluginIds: string[]
  publishedAt: string
}

export type MarketplacePluginDetailSummary = {
  plugin: MarketplacePluginSummary
  versions: MarketplacePluginVersionSummary[]
}

export type MarketplaceCategorySummary = {
  id: string
  label: string
  pluginCount: number
}

export type MarketplacePublisherSummary = {
  id: string
  slug: string
  displayName: string
  contactEmail: string
  ownerUserId: string
  verificationStatus: string
  status: string
  submissionCount: number
  createdAt: string
  updatedAt: string
}

export type MarketplacePublisherSubmissionSummary = {
  pluginVersionId: string
  publisherId: string
  pluginId: string
  pluginSlug: string
  pluginDisplayName: string
  pluginType: string
  version: string
  releaseChannel: string
  status: string
  bundleSha256: string | null
  reviewNotes: string | null
  manifest: unknown
  submittedAt: string
  submittedByActorId: string | null
  reviewedAt: string | null
  reviewedByActorId: string | null
}

export type MarketplacePublisherDetailSummary = {
  publisher: MarketplacePublisherSummary
  submissions: MarketplacePublisherSubmissionSummary[]
}

export type CreateMarketplacePublisherRequest = {
  slug: string
  displayName: string
  contactEmail: string
}

export type UpdateMarketplacePublisherVerificationRequest = {
  verificationStatus?: string
  status?: string
}

export type CreateMarketplacePublisherSubmissionRequest = {
  pluginSlug?: string
  releaseChannel?: string
  manifest: unknown
}

export type ReviewMarketplacePublisherSubmissionRequest = {
  reviewNotes?: string | null
}

export type DeploymentMarketplaceInstallSummary = {
  id: string
  deploymentId: string
  pluginId: string
  pluginSlug: string
  pluginDisplayName: string
  pluginType: string
  pluginVersionId: string
  pluginVersion: string
  status: string
  config: unknown
  secretRefs: unknown
  contributions: MarketplacePluginContributionSummary
  readinessStatus: string
  warnings: string[]
  entitlement: {
    pricingModel: string
    amount: number | null
    currency: string | null
    billingInterval: string | null
    status: string
    requiresEntitlement: boolean
    entitledForCompilation: boolean
    graceEndsAt: string | null
    accessEndsAt: string | null
    note: string | null
    updatedAt: string | null
  }
  liveState: string
  createdAt: string
  updatedAt: string
}

export type DeploymentMarketplaceInstallImpactSummary = {
  installId: string
  pluginId: string
  pluginDisplayName: string
  pluginType: string
  pluginVersion: string
  actionIds: string[]
  knowledgeSourceIds: string[]
  shellModuleIds: string[]
  shellCardIds: string[]
  automationWorkflowIds: string[]
  inferenceProfileIds: string[]
  inferenceEndpointProfileRefs: string[]
  specialistBundleIds: string[]
}

export type DeploymentMarketplaceImpactSummary = {
  deploymentId: string
  totalInstalls: number
  actionPluginCount: number
  dataPluginCount: number
  templatePluginCount: number
  automationPluginCount: number
  inferenceProfilePluginCount: number
  specialistPluginCount: number
  installedPluginIds: string[]
  actionIds: string[]
  knowledgeSourceIds: string[]
  shellModuleIds: string[]
  shellCardIds: string[]
  automationWorkflowIds: string[]
  inferenceProfileIds: string[]
  inferenceEndpointProfileRefs: string[]
  specialistBundleIds: string[]
  installs: DeploymentMarketplaceInstallImpactSummary[]
  recommendedPluginIds: string[]
  warnings: string[]
}

export type DeploymentMarketplaceInstallResolutionSummary = {
  install: DeploymentMarketplaceInstallSummary
  impact: DeploymentMarketplaceImpactSummary
}

export type CreateDeploymentMarketplaceInstallRequest = {
  pluginId: string
  pluginVersion: string
  config?: unknown
  secretRefs?: unknown
}

export type UpdateDeploymentMarketplaceInstallRequest = {
  expectedUpdatedAt?: string
  pluginVersion?: string
  status?: string
  config?: unknown
  secretRefs?: unknown
}

export type UpdateDeploymentMarketplaceEntitlementRequest = {
  status: string
  graceEndsAt?: string | null
  accessEndsAt?: string | null
  note?: string | null
}

export type DocumentStorageBindingSummary = {
  bindingRef: string
  deploymentId: string
  targetProfileId: string
  connectorType: 'S3_COMPATIBLE_OBJECT_STORAGE' | 'MOUNTED_FOLDER' | string
  status: string
  credentialsPresent: boolean
  safeMetadata: Record<string, unknown>
  updatedAt: string
}

export type UpsertDocumentStorageBindingRequest = {
  targetProfileId: string
  connectorType: 'S3_COMPATIBLE_OBJECT_STORAGE' | 'MOUNTED_FOLDER'
  endpoint?: string
  region?: string
  bucket?: string
  prefix?: string
  accessKey?: string
  secretKey?: string
  sessionToken?: string
  pathStyleAccess?: boolean
  objectVersioningAvailable?: boolean
  allowInsecureEndpoint?: boolean
  mountedRoot?: string
}

export type DocumentStorageBindingCommandOptions = {
  operationKey: string
  bindingSlotId?: string
  selectedProfileId?: string
}

export type DocumentConnectorStatus = {
  ready: boolean
  connectorType: string
  bindingRef: string | null
  scopeDigest: string | null
  objectVersioningAvailable: boolean
  errorCode: string | null
  checkedAt: string
}

export type DiscoveredDocumentSource = {
  objectReference: string
  displayName: string
  mediaType: string
  contentLength: number
  providerVersionDigest: string | null
  etagDigest: string | null
  lastModified: string | null
  providerRevisionFingerprint: string
  registeredSourceId: string | null
}

export type DocumentDiscoveryResult = {
  sources: DiscoveredDocumentSource[]
  nextCursor: string | null
}

export type DocumentSourceSummary = {
  sourceId: string
  datasetId: string
  displayName: string
  objectLocatorDigest: string
  connectorType: string
  connectorBindingRef: string | null
  mediaType: string
  contentLength: number
  candidateVersion: number
  activeVersion: number | null
  providerRevisionFingerprint: string
  providerVersionDigest: string | null
  etagDigest: string | null
  providerLastModified: string | null
  visibility: string
  status: string
  failureCode: string | null
  failureMessage: string | null
  updatedAt: string
}

export type DocumentWorkSummary = {
  workId: string
  operation: string
  submissionAttempt: number
  state: string
  terminal: boolean
  successful: boolean
  failureCode: string | null
  failureMessage: string | null
  lastObservedAt: string
}

export type DocumentManifestSummary = {
  manifestId: string
  sourceVersion: number
  providerRevisionFingerprint: string
  state: string
  chunkCount: number
  acceptedIndexWorkCount: number
  acceptedDeleteWorkCount: number
  indexSubmissionAttempt: number
  deleteSubmissionAttempt: number
  deletePurpose: string | null
  warnings: unknown[]
  failureCode: string | null
  failureMessage: string | null
  createdAt: string
  activatedAt: string | null
  supersededAt: string | null
  deletedAt: string | null
  work: DocumentWorkSummary[]
}

export type DocumentSourceDetail = {
  source: DocumentSourceSummary
  manifests: DocumentManifestSummary[]
}

export type DocumentPreviewResult = {
  extraction?: { format: string; textSections: number; characters: number; ocrSections: number; warnings: string[] } | null
  planId: string
  source: DocumentSourceSummary
  documentCount: number
  chunkCount: number
  totalContentLength: number
  chunksTruncated: boolean
  chunks: Array<{
    sourceDocumentId: string
    pageNumber?: number | null
    extractionMethod?: string | null
    chunkId: string
    chunkIndex: number
    chunkCount: number
    entityId: string
    contentPreview: string
    contentLength: number
    truncated: boolean
    contentFingerprint: string
    warnings: unknown[]
  }>
  warnings: unknown[]
}

export type DocumentOperationResult = {
  outcome: string
  source: DocumentSourceSummary
  manifest: DocumentManifestSummary | null
}

export type DocumentRetrievalProof = {
  query: string
  diagnostics?: Record<string, unknown>
  evidenceCount: number
  evidence: Array<{
    entityId: string
    sourceId: string
    sourceVersion: number
    sourceName: string
    chunkId: string
    chunkIndex: number
    content: string
    score: number
    metadata: Record<string, unknown>
  }>
  processingTimeMs: number
}

export type DocumentRetentionCleanupResult = {
  scope: string
  evidenceCutoff: string
  commandCutoff: string
  manifestsDeleted: number
  chunksDeleted: number
  workDeleted: number
  commandsDeleted: number
  completedAt: string
  customerSourceObjectsDeleted: boolean
}

export type DocumentRetentionStatus = {
  evidenceRetention: string
  commandRetention: string
  batchSize: number
  lastCleanup: DocumentRetentionCleanupResult | null
}

export type IntegrationSyncCounts = {
  sourceCount: number
  normalizedCount: number
  indexedCount: number
  deletedCount: number
  acceptedWorkCount: number
  completedWorkCount: number
  failedWorkCount: number
}

export type IntegrationSyncState = {
  sourceId: string
  status: string
  cursor: string | null
  sourceVersion: string | null
  providerCorrelationHeader: string | null
  providerCorrelationValue: string | null
  counts: IntegrationSyncCounts
  lastStartedAt: string | null
  lastSuccessAt: string | null
  lastErrorAt: string | null
  errorClass: string | null
  errorMessage: string | null
  updatedAt: string | null
}

export type IntegrationWorkState = {
  workId: string
  sourceId: string
  operation: string
  status: string
  errorCode: string | null
  createdAt: string
  updatedAt: string
}

export type IntegrationSourceSummary = {
  sourceId: string
  enabled: boolean
  connectionProfileRef: string
  protectedResourceBindingRef: string
  vectorSpace: string
  entityType: string
  scheduleSeconds: number
  state: IntegrationSyncState
  lagSeconds?: number
  freshnessState: string
  preflightState: string
  work?: IntegrationWorkState[]
}

export type IntegrationWebhookEvent = {
  sourceId: string
  eventId: string
  eventType: string
  status: string
  attemptCount: number
  duplicateCount: number
  replayCount: number
  errorClass: string | null
  receivedAt: string
  updatedAt: string
}

export type IntegrationWebhookSummary = {
  sourceId: string
  publicUrl?: string
  enabled: boolean
  registrationState: string
  manualReplayEnabled: boolean
  method: string
  signatureHeader: string
  verificationConfigured: boolean
  reconcileDataSourceRef: string
  counts: {
    expected: number
    received: number
    rejected: number
    duplicate: number
    replayed: number
    deadLetter: number
  }
  recentEvents: IntegrationWebhookEvent[]
}

export type DeploymentIntegrationOverview = {
  success: boolean
  persistence: { enabled: boolean; schema: string }
  connectionProfiles: Array<{
    profileId: string
    environment: string
    baseUrl: string
    approvedHosts: string[]
    authStrategy: string
    capabilityGrants: string[]
  }>
  protectedResources: Array<{
    bindingId: string
    connectionProfileRef: string
    environment: string
    resourceType: string
    displayValue?: string
    fingerprint: string
    capabilityGrants: string[]
  }>
  tokenPosture: Record<string, {
    status: string
    expiresAt: string | null
    lastErrorClass: string | null
  }>
  sources: IntegrationSourceSummary[]
  webhooks: IntegrationWebhookSummary[]
  runtimeDataSync: {
    enabled: boolean
    baseUrlConfigured: boolean
    serviceCredentialConfigured: boolean
  }
}

export type ConversationHandoverDispatch = {
  dispatchId: string
  handoverId: string
  dispatchType: string
  status: string
  attemptCount: number
  failureCode: string | null
  createdAt: string
  updatedAt: string
  retryEligible: boolean
}

export type ConversationHandoverCallback = {
  eventId: string
  eventType: string
  status: string
  attemptCount: number
  duplicateCount: number
  errorClass?: string
  receivedAt: string
  updatedAt: string
}

export type ConversationHandoverOperationsOverview = {
  success: boolean
  operatorConsoleUrl?: string
  runtime: {
    enabled: boolean
    channelBindingId: string
    handoverCounts: Record<string, number>
    dispatchCounts: Record<string, number>
    oldestPendingDispatchAt: string | null
    recentDispatches: ConversationHandoverDispatch[]
  }
  connector: {
    reachable: boolean
    statusCode: number
    status?: {
      enabled: boolean
      bindingId: string
      providerConfigured: boolean
      runtimeConfigured: boolean
      callbackRecoveryOwner: string
      manualCallbackReplaySupported: boolean
      rejectedCallbackCount: number
      callbackCounts: Record<string, number>
      recentCallbacks: ConversationHandoverCallback[]
    }
  }
}

export type CreateMarketplaceTemplateBootstrapRequest = {
  pluginVersion?: string
  name: string
  environment: string
  templateId?: string
  vectorProvisioningMode?: string
  customerId?: string
  tenantId?: string
}

export type DeploymentConfigReferenceSummary = {
  stage: string
  referenceId: string | null
  referenceLabel: string
  configHash: string | null
  updatedAt: string | null
  available: boolean
}

export type DeploymentConfigSectionDiffSummary = {
  key: string
  label: string
  draftValue: string
  latestPublishedValue: string
  liveValue: string
  draftMatchesLatestPublished: boolean
  draftMatchesLive: boolean
  liveMatchesLatestPublished: boolean
  driftState: string
  summaryMessage: string
}

export type DeploymentConfigTemplateSourceSummary = {
  templateId: string
  templateName: string
  templateDescription: string
  llmProvider: string
  embeddingProvider: string
  vectorStrategy: string
  vectorProvisioningMode: string
  runtimeProfile: string
  connectorProfile: string
  repository: string
  branch: string
  repositoryOverride: string | null
  branchOverride: string | null
  overrideActive: boolean
}

export type DeploymentConfigDiffCenterSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  draft: DeploymentConfigReferenceSummary
  latestPublished: DeploymentConfigReferenceSummary
  live: DeploymentConfigReferenceSummary
  templateSource: DeploymentConfigTemplateSourceSummary
  sections: DeploymentConfigSectionDiffSummary[]
  summaryMessage: string
}

export type DeploymentArtifactBundleSummary = {
  deploymentId: string
  deploymentVersionId: string
  versionLabel: string
  configHash: string
  actionsArtifactUrl: string
  entityArtifactUrl: string
  routingArtifactUrl: string
  promptArtifactUrl: string
  manifestUrl: string
}

export type DeploymentServiceConfigFieldSummary = {
  key: string
  label: string
  valueSummary: string
  required: boolean
  configured: boolean
  source: string
  guidance: string
}

export type DeploymentServiceConfigIssueSummary = {
  severity: string
  code: string
  path: string
  message: string
}

export type DeploymentServiceConfigSummary = {
  key: string
  label: string
  surfaceType: string
  platformManaged: boolean
  purpose: string
  status: string
  baseUrl: string | null
  requiredFieldCount: number
  configuredRequiredFieldCount: number
  fields: DeploymentServiceConfigFieldSummary[]
  issues: DeploymentServiceConfigIssueSummary[]
  summaryMessage: string
}

export type DeploymentServiceConfigModelSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  services: DeploymentServiceConfigSummary[]
  summaryMessage: string
}

export type DeploymentNavigationProviderSummary = {
  provider: string
  mode: string
  projectName: string | null
  projectId: string | null
  projectUrl: string | null
  workspaceId: string | null
  repository: string
  branch: string
  available: boolean
  summaryMessage: string
}

export type DeploymentNavigationSurfaceSummary = {
  key: string
  label: string
  surfaceType: string
  platformManaged: boolean
  purpose: string
  serviceName: string | null
  rootDir: string | null
  dockerfilePath: string | null
  primaryUrl: string | null
  docsUrl: string | null
  openApiUrl: string | null
  adminUrl: string | null
  available: boolean
  summaryMessage: string
}

export type DeploymentNavigationRelationshipSummary = {
  key: string
  fromLabel: string
  toLabel: string
  flowType: string
  summaryMessage: string
}

export type DeploymentServiceNavigationSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  provider: DeploymentNavigationProviderSummary
  surfaces: DeploymentNavigationSurfaceSummary[]
  relationships: DeploymentNavigationRelationshipSummary[]
  summaryMessage: string
}

export type DeploymentRemediationActionSummary = {
  key: string
  label: string
  description: string
  category: string
  severity: string
  requiredRole: string
  available: boolean
  requiresConfirmation: boolean
  requiresReason: boolean
  requiresApproval: boolean
  blockedReason: string | null
  confirmationText: string
  operatorGuidance: string | null
}

export type DeploymentRemediationSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  actions: DeploymentRemediationActionSummary[]
  summaryMessage: string
  providerDriftDetected: boolean
  providerDriftStatus: string
  providerDriftMessage: string | null
  managedVectorDriftDetected: boolean
  managedVectorDriftStatus: string
  managedVectorDriftMessage: string | null
}

export type DeploymentRemediationExecutionSummary = {
  actionKey: string
  status: string
  message: string
  referenceType: string
  referenceId: string
}

export type DeploymentProductionReadinessAreaSummary = {
  key: string
  label: string
  status: string
  score: number
  message: string
}

export type DeploymentProductionReadinessOwnerSummary = {
  status: string
  totalAssigned: number
  adminCount: number
  operatorCount: number
  editorCount: number
  viewerCount: number
  message: string
}

export type DeploymentProductionReadinessScorecardSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  overallStatus: string
  overallScore: number
  latestReleaseStatus: string
  latestVerificationStatus: string
  ownership: DeploymentProductionReadinessOwnerSummary
  areas: DeploymentProductionReadinessAreaSummary[]
  summaryMessage: string
}

export type DeploymentProviderConnectivityProbeSummary = {
  key: string
  label: string
  status: string
  endpoint: string
  message: string
}

export type DeploymentSecretResolutionSummary = {
  deploymentId: string
  secretPurpose: string
  displayName: string
  paired: boolean
  resolved: boolean
  bindingMode: string | null
  scopeType: string | null
  ownerType: string | null
  secretName: string | null
  secondarySecretName: string | null
  fallbackUsed: boolean
  reasonCode: string
  diagnosticMessage: string
}

export type DeploymentProviderConnectivitySummary = {
  deploymentId: string
  deploymentName: string
  llmProvider: string
  embeddingProvider: string
  vectorStrategy: string
  vectorProvisioningMode: string
  managedVectorProvisioningEnabled: boolean
  managedVectorProvisioningMode: string
  managedVectorTargets: string[]
  managedVectorSummaryMessage: string
  effectiveSecretResolutions: DeploymentSecretResolutionSummary[]
  probes: DeploymentProviderConnectivityProbeSummary[]
  summaryMessage: string
}

export type DeploymentProviderType = 'RAILWAY_STUB' | 'RAILWAY_API' | 'COOLIFY' | 'CUSTOMER_HOSTED_COMPOSE' | string

export type DeploymentTargetProfileSummary = {
  id: string
  name: string
  providerType: DeploymentProviderType
  environmentName: string
  region: string | null
  active: boolean
  defaultForRuntime: boolean
  defaultForRestartableServices: boolean
  platformServicesAllowed: boolean
  sourceStrategy: string
  credentialRefId: string | null
  providerConfig: unknown
  networkPolicy: unknown
  resourceDefaults: unknown
  createdAt: string
  updatedAt: string
}

export type DeploymentProviderPreflightSummary = {
  targetProfileId: string
  providerType: DeploymentProviderType
  status: string
  message: string
  baseUrl: string | null
  version: string | null
  checks: string[]
  details: unknown
  checkedAt: string
}

export type PatchDeploymentTargetProfileRequest = {
  active?: boolean
  defaultForRuntime?: boolean
  defaultForRestartableServices?: boolean
  platformServicesAllowed?: boolean
}

export type UpdateDeploymentTargetProfilePlacementRequest = {
  serverUuid: string
  destinationUuid: string
  expectedCurrentServerUuid?: string
  expectedCurrentDestinationUuid?: string
}

export type DeploymentProviderResourceHandleSummary = {
  id: string
  deploymentId: string
  releaseId: string
  targetProfileId: string
  providerType: DeploymentProviderType
  resourceKind: string
  providerResourceUuid: string
  providerProjectUuid: string | null
  providerEnvironmentUuid: string | null
  providerServerUuid: string | null
  fqdn: string | null
  status: string
  lastObservedStatus: string | null
  lastObservedAt: string | null
  metadata: unknown
  createdAt: string
  updatedAt: string
}

export type DeploymentProviderResourceStatusSummary = {
  handleId: string
  providerType: DeploymentProviderType
  providerResourceUuid: string
  status: string
  observedStatus: string | null
  fqdn: string | null
  details: unknown
  observedAt: string
}

export type DeploymentProviderResourceActionSummary = {
  handleId: string
  providerType: DeploymentProviderType
  action: string
  status: string
  message: string
  providerOperationId: string | null
  details: unknown
  requestedAt: string
}

export type DeploymentProviderResourceLogsSummary = {
  handleId: string
  providerType: DeploymentProviderType
  providerResourceUuid: string
  lines: number
  logs: string
  fetchedAt: string
}

export type DeploymentProviderResourceLifecycleSummary = {
  handleId: string
  deploymentId: string
  releaseId: string | null
  targetProfileId: string
  providerType: DeploymentProviderType
  resourceKind: string
  fqdn: string | null
  previousStatus: string | null
  status: string
  proposedAction: string | null
  reason: string | null
  metadata: unknown
  updatedAt: string
}

export type DeploymentProviderResourceOrphanScanSummary = {
  deploymentId: string
  marked: boolean
  candidateCount: number
  candidates: DeploymentProviderResourceLifecycleSummary[]
  message: string
}

export type DeploymentPracticalPromotionRequest = {
  consumerId: string
  expectedBindingRevision: number
  stagingReleaseId: string
  productionTargetProfileId: string
  candidateFingerprint?: string
  operationKey?: string
}

export type DeploymentPracticalPromotionActivationRequest = {
  productionReleaseId: string
  consumerId: string
  markStagingSuperseded?: boolean
  reason?: string
  expectedBindingRevision: number
  operationKey: string
}

export type DeploymentPracticalPromotionRollbackRequest = {
  consumerId: string
  rollbackDeploymentId: string
  rollbackReleaseId: string
  rollbackTargetProfileId?: string
  reason?: string
  expectedBindingRevision: number
  operationKey: string
}

export type DeploymentPracticalPromotionSummary = {
  status: string
  message: string
  deploymentId: string
  versionId: string
  stagingTargetProfileId: string
  productionTargetProfileId: string
  stagingReleaseId: string | null
  stagingReleaseStatus: string | null
  productionReleaseId: string | null
  productionReleaseStatus: string | null
  consumer: PlatformConsumerSummary | null
  resources: DeploymentProviderResourceLifecycleSummary[]
  candidateFingerprint: string | null
  hostedDocumentSelection: Array<{ uploadId: string; connectionId: string; filename: string; sha256: string; datasetId: string; publicApproved: boolean }>
}

export type DeploymentSecretUsageItemSummary = {
  secretName: string
  displayName: string
  required: boolean
  present: boolean
  source: string
  status: string
  usedByServices: string[]
  configPaths: string[]
  summaryMessage: string
  secretPurpose: string | null
  effectiveResolution: DeploymentSecretResolutionSummary | null
}

export type DeploymentSecretLiteralRiskSummary = {
  service: string
  path: string
  message: string
}

export type DeploymentSecretUsageSummary = {
  deploymentId: string
  secrets: DeploymentSecretUsageItemSummary[]
  literalRisks: DeploymentSecretLiteralRiskSummary[]
  missingRequiredCount: number
  literalRiskCount: number
  summaryMessage: string
}

export type DeploymentSecurityGovernanceCheckSummary = {
  key: string
  label: string
  status: string
  valueSummary: string
  message: string
  guidance: string
}

export type DeploymentSecurityGovernanceAreaSummary = {
  key: string
  label: string
  status: string
  blockedCount: number
  warningCount: number
  checks: DeploymentSecurityGovernanceCheckSummary[]
  summaryMessage: string
}

export type DeploymentSecurityGovernanceSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  areas: DeploymentSecurityGovernanceAreaSummary[]
  blockedCount: number
  warningCount: number
  summaryMessage: string
}

export type DeploymentIntegrationSummary = {
  preferredIntegrationMode: string
  preferredChatBaseUrl: string | null
  preferredCrudBaseUrl: string | null
  preferredChatQueryUrl: string | null
  preferredSuggestionsUrl: string | null
  preferredConversationsUrl: string | null
  preferredConversationItemUrlTemplate: string | null
  preferredOperationalBaseUrl: string | null
  preferredConnectorOverviewUrl: string | null
  preferredConnectorHealthUrl: string | null
  preferredConnectorActionsOverviewUrl: string | null
  preferredConnectorConfigUrl: string | null
  preferredConnectorLogsUrl: string | null
  preferredAuthContextUrl: string | null
  preferredAuthOverviewUrl: string | null
  verifiedAuthContextRequired: boolean
  trustedBackendAuthorizationHeader: string | null
  privateRuntimeAssertionValidationConfigured: boolean
  privateRuntimeAuthorizationHeader: string | null
  privateRuntimeTokenScheme: string | null
  trustedBackendAcceptedIssuerPolicyConfigured: boolean
  trustedBackendAcceptedAudiencePolicyConfigured: boolean
  trustedBackendPlatformDefaultIssuerPolicy: boolean
  externalTrustedBackendIntegrationReady: boolean
  publicRuntimeBootstrapUrl: string | null
  publicRuntimeAuthorizationHeader: string | null
  publicRuntimeTokenScheme: string | null
  publicRuntimeTokenIssuerHint: string | null
  publicRuntimeDefaultAudience: string | null
  runtimeAuthMode: string | null
  hostBackedRuntimeRequired: boolean
  connectorInternalOnly: boolean
  trustedBackendCallerAuthConfigured: boolean
  publicRuntimeTokenValidationConfigured: boolean
  anonymousBootstrapSupported: boolean
  publicRuntimeAcceptedIssuerPolicyConfigured: boolean
  publicRuntimeAcceptedAudiencePolicyConfigured: boolean
  browserDirectRuntimeAccessSupported: boolean
  browserDirectChatBaseUrl: string | null
  browserDirectCrudBaseUrl: string | null
  backendMediatedRuntimeBaseUrl: string | null
  guidance: string | null
}

export type DeploymentSourceOfTruthGeneratedSummary = {
  provisioningMode: string | null
  artifactStrategy: string | null
  projectName: string | null
  repository: string | null
  branch: string | null
  runtimeServiceName: string | null
  runtimeDockerfilePath: string | null
  runtimeBaseUrl: string | null
  connectorProvisioned: boolean
  restConnectorServiceName: string | null
  restConnectorDockerfilePath: string | null
  vectorizationRunnerServiceName: string | null
  vectorizationRunnerDockerfilePath: string | null
}

export type DeploymentProviderLiveFieldDriftSummary = {
  key: string
  label: string
  expectedValue: string | null
  actualValue: string | null
  driftState: string
  summaryMessage: string
}

export type DeploymentProviderLiveEnvVarDriftSummary = {
  key: string
  sensitive: boolean
  driftState: string
  expectedValue: string | null
  actualValue: string | null
  summaryMessage: string
}

export type DeploymentProviderLiveServiceSummary = {
  key: string
  label: string
  serviceId: string | null
  status: string
  summaryMessage: string
  rootDirectory: DeploymentProviderLiveFieldDriftSummary
  dockerfilePath: DeploymentProviderLiveFieldDriftSummary
  repository: DeploymentProviderLiveFieldDriftSummary
  branch: DeploymentProviderLiveFieldDriftSummary
  publicBaseUrl: DeploymentProviderLiveFieldDriftSummary
  expectedEnvCount: number
  matchingEnvCount: number
  missingEnvCount: number
  mismatchedEnvCount: number
  envVars: DeploymentProviderLiveEnvVarDriftSummary[]
}

export type DeploymentProviderLiveReadbackSummary = {
  available: boolean
  status: string
  summaryMessage: string
  projectId: string | null
  projectName: string | null
  environmentId: string | null
  environmentName: string | null
  runtime: DeploymentProviderLiveServiceSummary
  restConnector: DeploymentProviderLiveServiceSummary
  vectorizationRunner: DeploymentProviderLiveServiceSummary | null
}

export type DeploymentRailwayLiveFieldDriftSummary = DeploymentProviderLiveFieldDriftSummary
export type DeploymentRailwayLiveEnvVarDriftSummary = DeploymentProviderLiveEnvVarDriftSummary
export type DeploymentRailwayLiveServiceSummary = DeploymentProviderLiveServiceSummary
export type DeploymentRailwayLiveReadbackSummary = DeploymentProviderLiveReadbackSummary

export type DeploymentManagedVectorResourceSummary = {
  id: string
  deploymentId: string
  deploymentVersionId: string | null
  deploymentReleaseId: string | null
  vendor: string
  vectorStrategy: string
  vectorProvisioningMode: string
  managedMode: string
  resourceType: string
  resourceName: string
  resourceReference: string | null
  endpoint: string | null
  resourceStatus: string
  provisioningState: string | null
  secretReferenceNames: string[]
  details: unknown
  driftState: string
  driftMessage: string | null
  deletionStatus: string | null
  deletionOperationId: string | null
  deletionRequestedAt: string | null
  createdAt: string
  updatedAt: string
}

export type DeploymentManagedVectorStateSummary = {
  status: string
  managedRequested: boolean
  vectorStrategy: string
  vectorProvisioningMode: string
  driftDetected: boolean
  driftStatus: string
  activeResourceCount: number
  detachedResourceCount: number
  driftedResourceCount: number
  resources: DeploymentManagedVectorResourceSummary[]
  driftMessage: string | null
  summaryMessage: string
}

export type DeploymentTenantScopedVectorRegistrySummary = {
  status: string
  recordId: string | null
  activeRecordCount: number
  historicalRecordCount: number
  lastUpdatedAt: string | null
  cleanupReadinessStatus: string
  cleanupReadinessMessage: string
  message: string
}

export type DeploymentTenantScopedVectorSummary = {
  status: string
  vectorStrategy: string
  vectorProvisioningMode: string
  vectorStoragePosture: string
  sharedStorage: boolean
  lifecycleOwner: string
  customerId: string | null
  customerName: string
  tenantId: string | null
  tenantName: string
  scopeType: string
  rootResourceLabel: string | null
  rootResourceValue: string | null
  scopePrefix: string | null
  tenantHandle: string | null
  scopePattern: string | null
  migrationLocked: boolean
  migrationMessage: string
  backupRestorePosture: string
  registry: DeploymentTenantScopedVectorRegistrySummary | null
  summaryMessage: string
}

export type DeploymentSourceOfTruthSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  templateSource: DeploymentConfigTemplateSourceSummary
  draft: DeploymentConfigReferenceSummary
  latestPublished: DeploymentConfigReferenceSummary
  live: DeploymentConfigReferenceSummary
  latestRelease: DeploymentReleaseSummary | null
  latestPublishedArtifacts: DeploymentArtifactBundleSummary | null
  liveArtifacts: DeploymentArtifactBundleSummary | null
  managedVector: DeploymentManagedVectorStateSummary
  tenantScopedVector: DeploymentTenantScopedVectorSummary
  generated: DeploymentSourceOfTruthGeneratedSummary
  liveProviderReadback?: DeploymentProviderLiveReadbackSummary | null
  liveRailwayReadback: DeploymentProviderLiveReadbackSummary
  summaryMessage: string
}

export type DeploymentDraftResponse = {
  id: string
  deploymentId: string
  revisionNumber: number
  status: string
  actionsConfig: unknown
  entityConfig: unknown
  routingConfig: unknown
  providerConfig: unknown
  securityConfig: unknown
  promptConfig: unknown
  knowledgeSourceConfig: unknown
  shellConfig: unknown
  marketplaceDatasetConfig: unknown
  behaviorConfig: unknown
  entityConfigContractVersion: string | null
  createdAt: string
  updatedAt: string
}

export type EntityConfigMigrationMessage = {
  code: string
  path: string
  message: string
}

export type EntityConfigMigrationReport = {
  sourceContractVersion: string
  targetContractVersion: string
  migrationRequired: boolean
  blocked: boolean
  beforeHash: string
  afterHash: string
  convertedEntityTypes: string[]
  droppedKeys: string[]
  warnings: EntityConfigMigrationMessage[]
  blockers: EntityConfigMigrationMessage[]
  vectorRebuildRequired: boolean
}

export type DeploymentEntityConfigMigrationSummary = {
  deploymentId: string
  draftId: string
  currentContractVersion: string
  applied: boolean
  report: EntityConfigMigrationReport
  migratedConfig: unknown
  evaluatedAt: string
}

export type DeploymentWebhookDeliverySummary = {
  id: string
  actionName: string
  eventType: string
  targetRef: string
  status: string
  attemptCount: number
  maxAttempts: number
  lastStatusCode: number | null
  lastError: string | null
  deploymentId: string | null
  conversationId: string | null
  requestId: string | null
  nextAttemptAt: string | null
  claimedAt: string | null
  deliveredAt: string | null
  createdAt: string | null
  updatedAt: string | null
  retryEligible: boolean
}

export type DeploymentWebhookOverviewSummary = {
  success: boolean
  contractVersion: string
  retrySupported: boolean
  counts: Record<string, number>
  recentDeliveries: DeploymentWebhookDeliverySummary[]
  retryEligibleCount: number
  limit: number
}

export type DeploymentWebhookRetrySummary = {
  success: boolean
  deliveryId: string
  status: string
  nextAttemptAt: string | null
  summaryMessage: string
}

export type DeploymentPromptRevisionSummary = {
  id: string
  deploymentId: string
  sourceDraftId: string
  revisionLabel: string
  revisionSummary: string | null
  createdByActorId: string
  createdByDisplayName: string | null
  populatedPromptCount: number
  createdAt: string
}

export type DeploymentPromptBaselineSummary = {
  deploymentId: string
  versionId: string | null
  versionLabel: string | null
  publishedAt: string | null
  populatedPromptCount: number
  promptConfig: unknown
}

export type DeploymentPocChatTurnSummary = {
  timestamp: string | null
  userQuery: string | null
  aiResponse: string | null
}

export type DeploymentPocConversationResponse = {
  id: string | null
  subjectId: string | null
  status: string | null
  createdAt: string | null
  lastInteractionAt: string | null
  turns: DeploymentPocChatTurnSummary[]
}

export type DeploymentPocDatasetSummary = {
  configSource: string
  profileId: string
  profileLabel: string
  profileDescription: string
  upstreamBaseUrl: string | null
  entityTypes: string[]
}

export type DeploymentPocRuntimeIndexingSummary = {
  available: boolean
  vectorDb: string | null
  countsByEntityType: Record<string, number>
  totalVectors: number
  supportsVectorScan: boolean
}

export type DeploymentPocMigrationSourceSummary = {
  key: string
  label: string
  description: string
}

export type DeploymentPocMigrationCheckSummary = {
  key: string
  label: string
  status: string
  message: string
}

export type DeploymentPocMigrationGuideSummary = {
  suggestedDatasetLabel: string
  maxRecordsPerRun: number
  maxContentLength: number
  defaultVectorSpace: string
  supportedVectorSpaces: string[]
  supportedSources: DeploymentPocMigrationSourceSummary[]
  readinessChecks: DeploymentPocMigrationCheckSummary[]
  warnings: string[]
}

export type DeploymentPocResetCapabilities = {
  clearRuntimeVectors: boolean
  resetConversation: boolean
}

export type DeploymentPocImportRecordRequest = {
  id: string
  content?: string
  entity?: Record<string, unknown>
  metadata?: Record<string, unknown>
}

export type DeploymentPocImportRequest = {
  datasetLabel?: string
  vectorSpace: string
  records: DeploymentPocImportRecordRequest[]
}

export type DeploymentPocImportRunSummary = {
  id: string
  deploymentId: string
  datasetLabel: string
  sourceType: string
  vectorSpace: string
  status: string
  recordCount: number
  importedCount: number
  failedCount: number
  errorMessage: string | null
  createdByActorId: string
  createdByDisplayName: string | null
  createdAt: string | null
}

export type DeploymentPocAuthPath = 'PLATFORM_PRIVATE' | 'PUBLIC_AUTHENTICATED' | 'PUBLIC_ANONYMOUS'

export type DeploymentPocPromptSessionSummary = {
  id: string | null
  deploymentId: string
  actorId: string
  actorDisplayName: string | null
  sessionLabel: string | null
  active: boolean
  promptKeyCount: number
  promptKeys: string[]
  updatedAt: string | null
}

export type DeploymentPocWorkspaceSummary = {
  dataset: DeploymentPocDatasetSummary
  indexing: DeploymentPocRuntimeIndexingSummary
  migration: DeploymentPocMigrationGuideSummary
  resetCapabilities: DeploymentPocResetCapabilities
  recentImports: DeploymentPocImportRunSummary[]
  warnings: string[]
}

export type DeploymentPocRuntimeResetRequest = {
  confirm: boolean
  reason?: string
}

export type DeploymentPocRuntimeResetResponse = {
  success: boolean
  clearedVectors: boolean
  removedVectors: number
  message: string | null
  warnings: string[]
}

export type DeploymentPocScenarioSummary = {
  id: string
  source: string
  title: string
  category: string
  prompt: string
  expectedOutcome: string | null
  editable: boolean
  createdAt: string | null
}

export type UpsertDeploymentPocScenarioRequest = {
  title: string
  category?: string
  prompt: string
  expectedOutcome?: string
}

export type DeploymentPocChatQueryRequest = {
  query: string
  conversationId?: string
  mode?: string
  position?: string
  promptPreview?: Record<string, string>
  authPath?: DeploymentPocAuthPath
}

export type UpdateDeploymentPocPromptSessionRequest = {
  sessionLabel?: string
  promptPreview: Record<string, string>
}

export type DeploymentPocTraceDocumentSummary = {
  id: string | null
  title: string | null
  vectorSpace: string | null
  score: number | null
  source: string | null
  url: string | null
}

export type DeploymentPocTraceSummary = {
  resultType: string | null
  success: boolean
  message: string | null
  errorCode: string | null
  executedAction: string | null
  answer: string | null
  actionSummary: string | null
  routingStrategy: string | null
  vectorSpaces: string[]
  candidateVectorSpaces: string[]
  childResultTypes: string[]
  runtimeRequestDurationMs: number | null
  runtimeAuthResolutionMs: number | null
  runtimeContextBuildMs: number | null
  runtimeOrchestrationCallDurationMs: number | null
  runtimeNonPipelineDurationMs: number | null
  pipelineDurationMs: number | null
  extractionProcessingTimeMs: number | null
  extractionProviderProcessingTimeMs: number | null
  extractionLlmCalls: number | null
  extractionAttempts: number | null
  extractionModel: string | null
  extractionPath: string | null
  retrievalProcessingTimeMs: number | null
  embeddingProcessingTimeMs: number | null
  embeddingProviderProcessingTimeMs: number | null
  embeddingCacheHit: boolean | null
  embeddingProviderName: string | null
  embeddingModel: string | null
  responseGenerationProcessingTimeMs: number | null
  responseGenerationProviderProcessingTimeMs: number | null
  responseGenerationModel: string | null
  responseGenerationPath: string | null
  searchProcessingTimeMs: number | null
  stepDurationsMs: Record<string, number>
  documentCount: number
  documents: DeploymentPocTraceDocumentSummary[]
  actionValidation: unknown | null
}

export type DeploymentPocRuntimeAuthContextSummary = {
  subjectId: string | null
  subjectType: string | null
  authMode: string | null
  callerType: string | null
  sessionId: string | null
  deploymentId: string | null
  customerId: string | null
  tenantId: string | null
  issuer: string | null
  expiresAt: string | null
  grantedScopes: string[]
  warnings: string[]
}

export type DeploymentPocChatQueryResponse = {
  success: boolean
  message: string | null
  conversationId: string | null
  sessionId: string | null
  result: unknown
  traceSummary: DeploymentPocTraceSummary | null
}

export type DeploymentPocChatSuggestionsRequest = {
  content?: string
  maxSuggestions?: number
  authPath?: DeploymentPocAuthPath
}

export type DeploymentPocChatSuggestionsResponse = {
  success: boolean
  message: string | null
  suggestions: string[]
  raw: string | null
}

export type DeploymentVersionSummary = {
  id: string
  deploymentId: string
  sourceDraftId: string
  versionLabel: string
  status: string
  configHash: string
  reindexRequired: boolean
  publishedAt: string
  entityConfigContractVersion: string | null
  aiFabricFrameworkVersion: string | null
  behaviorType: string | null
  behaviorContractVersion: string | null
  sourceCapabilityManifestRequired: boolean
}

export type DeploymentSourceArtifactSummary = {
  id: string
  serviceName: string
  artifactType: string
  imageRepository: string
  imageTag: string
  imageDigest: string | null
  imageReference: string
  gitCommitSha: string | null
  buildRunId: string | null
  sbomRef: string | null
  promotionChannel: string | null
  capabilityManifest: unknown
  capabilityManifestHash: string | null
  createdAt: string
  promotedAt: string | null
}

export type CreateDeploymentSourceArtifactRequest = {
  serviceName: string
  artifactType: 'DOCKER_IMAGE'
  imageRepository: string
  imageTag: string
  imageDigest?: string
  gitCommitSha?: string
  buildRunId?: string
  sbomRef?: string
  promotionChannel?: string
  capabilityManifest: unknown
}

export type DeploymentPlanEnvVarSummary = {
  key: string
  value: string
}

export type DeploymentServicePlanSummary = {
  serviceName: string
  rootDir: string | null
  dockerfilePath?: string | null
  baseUrl: string
  env: DeploymentPlanEnvVarSummary[]
}

export type DeploymentProvisioningStepSummary = {
  order: number
  key: string
  description: string
}

export type DeploymentProvisioningArtifactUrlsSummary = {
  actions: string
  entities: string
  routing: string
  prompts: string
  knowledgeSources?: string | null
  shell?: string | null
  manifest: string
}

export type DeploymentProvisioningServicesSummary = {
  runtime: DeploymentServicePlanSummary
  restConnector: DeploymentServicePlanSummary
  vectorizationRunner?: DeploymentServicePlanSummary | null
  embeddingWorker?: DeploymentServicePlanSummary | null
}

export type DeploymentProvisioningPlanSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  templateId: string
  versionId: string
  versionLabel: string
  configHash: string
  mode: string
  projectName: string
  repository: string
  branch: string
  workspaceId: string | null
  artifactStrategy: string
  artifactUrls: DeploymentProvisioningArtifactUrlsSummary
  services: DeploymentProvisioningServicesSummary
  steps: DeploymentProvisioningStepSummary[]
}

export type RailwayEnvVarSummary = DeploymentPlanEnvVarSummary
export type RailwayServicePlanSummary = DeploymentServicePlanSummary
export type RailwayProvisioningStepSummary = DeploymentProvisioningStepSummary

export type RailwayPreflightCheckSummary = {
  key: string
  status: string
  message: string
  details: string | null
}

export type RailwayPreflightSummary = {
  mode: string
  ready: boolean
  checkedAt: string
  publicBaseUrl: string
  workspaceId: string | null
  workspaceName: string | null
  repository: string
  branch: string
  checks: RailwayPreflightCheckSummary[]
}

export type RailwayWorkspaceCleanupOwnerSummary = {
  deploymentId: string
  deploymentName: string
  environment: string
  archived: boolean
}

export type RailwayWorkspaceOrphanServiceSummary = {
  serviceId: string
  serviceName: string
  projectId: string
  projectName: string
  ownershipState: string
  platformManagedCandidate: boolean
  deletable: boolean
  sourceRepository: string | null
  sourceBranch: string | null
  owners: RailwayWorkspaceCleanupOwnerSummary[]
  summaryMessage: string
}

export type RailwayWorkspaceProjectCleanupSummary = {
  projectId: string
  projectName: string
  ownershipState: string
  platformManagedCandidate: boolean
  deletable: boolean
  totalServiceCount: number
  owners: RailwayWorkspaceCleanupOwnerSummary[]
  orphanServices: RailwayWorkspaceOrphanServiceSummary[]
  summaryMessage: string
}

export type RailwayWorkspaceCleanupSummary = {
  available: boolean
  status: string
  workspaceId: string | null
  workspaceName: string | null
  projectCount: number
  orphanProjectCount: number
  orphanServiceCount: number
  projects: RailwayWorkspaceProjectCleanupSummary[]
  summaryMessage: string
}

export type RailwayWorkspaceCleanupExecutionSummary = {
  status: string
  message: string
  deletedProjectCount: number
  deletedServiceCount: number
  deletedProjectIds: string[]
  deletedServiceIds: string[]
  skippedIds: string[]
}

export type RailwayProvisioningPlanSummary = DeploymentProvisioningPlanSummary

export type DeploymentReleaseSummary = {
  id: string
  deploymentId: string
  deploymentVersionId: string
  status: string
  verificationStatus: string
  provisioningStatus: string
  provisioningTarget: string
  targetProfileId: string | null
  providerType: DeploymentProviderType | null
  sourceArtifactId: string | null
  providerResourceHandleId: string | null
  currentStepKey: string | null
  currentStepDescription: string | null
  errorMessage: string | null
  verificationRunId: string | null
  provisioningDetails: unknown
  createdAt: string
  appliedAt: string
  updatedAt: string
}

export type DeploymentVerificationRunSummary = {
  id: string
  deploymentId: string
  releaseId: string
  deploymentVersionId: string
  verificationType: string
  status: string
  summaryMessage: string
  checks: unknown
  createdAt: string
  completedAt: string
}

export type DeploymentHostedVerificationRunSummary = {
  id: string
  deploymentId: string
  releaseId: string
  deploymentVersionId: string
  verificationProfile: string
  runnerType: string
  scriptPath: string
  status: string
  verifyWrite: boolean
  summaryMessage: string
  logOutput: string
  diagnostics: DeploymentHostedVerificationDiagnosticsSummary
  exitCode: number | null
  createdAt: string
  startedAt: string | null
  completedAt: string | null
}

export type DeploymentHostedVerificationStepSummary = {
  status: string
  section: string | null
  message: string
  rawLine: string
}

export type DeploymentHostedVerificationDiagnosticsSummary = {
  headline: string
  passCount: number
  warningCount: number
  failCount: number
  lastPassMessage: string | null
  lastWarningMessage: string | null
  lastFailureMessage: string | null
  steps: DeploymentHostedVerificationStepSummary[]
}

export type DeploymentHostedVerificationDispatchSummary = {
  deploymentId: string
  releaseId: string
  deploymentVersionId: string
  profile: string
  verifyWrite: boolean
  summaryMessage: string
  run: DeploymentHostedVerificationRunSummary
}

export type DeploymentVerificationRolloutItemSummary = {
  key: string
  displayName: string
  description: string
  verificationProfile: string
  writeVerificationSupported: boolean
  deploymentId: string | null
  environment: string
  exists: boolean
  archived: boolean
  verificationReady: boolean
  deploymentStatus: string | null
  activeVersionId: string | null
  latestReleaseStatus: string | null
  latestProvisioningStatus: string | null
  latestVerificationStatus: string | null
  runtimeBaseUrl: string | null
  connectorProvisioned: boolean
  readinessMessage: string
  missingPrerequisites: string[]
}

export type DeploymentVerificationRolloutSummary = {
  summaryMessage: string
  items: DeploymentVerificationRolloutItemSummary[]
}

export type PlatformVerificationSuiteStageDefinitionSummary = {
  key: string
  label: string
  stageType: string
  targetRef: string | null
  blocking: boolean
  description: string
}

export type PlatformVerificationSuiteDefinitionSummary = {
  key: string
  label: string
  description: string
  releaseBlocking: boolean
  stages: PlatformVerificationSuiteStageDefinitionSummary[]
}

export type PlatformVerificationSuiteStageRunSummary = {
  id: string
  stageOrder: number
  stageKey: string
  stageLabel: string
  stageType: string
  targetRef: string | null
  blocking: boolean
  status: string
  summaryMessage: string
  details: unknown
  logOutput: string
  createdAt: string
  startedAt: string | null
  completedAt: string | null
}

export type PlatformVerificationSuiteRunSummary = {
  id: string
  suiteKey: string
  suiteLabel: string
  status: string
  releaseBlocking: boolean
  summaryMessage: string
  requestedByActorId: string
  requestedByRole: string
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  stages: PlatformVerificationSuiteStageRunSummary[]
}

export type PlatformVerificationSuiteDispatchSummary = {
  suiteKey: string
  summaryMessage: string
  run: PlatformVerificationSuiteRunSummary
}

export type PlatformVerificationReleaseGateSummary = {
  suiteKey: string
  suiteLabel: string
  ready: boolean
  status: string
  summaryMessage: string
  freshnessWindow: string
  evaluatedAt: string
  expiresAt: string | null
  latestRun: PlatformVerificationSuiteRunSummary | null
}

export type ShopifyReadinessAuditChecklistItemSummary = {
  key: string
  label: string
  category: string
  blocking: boolean
  passCriteria: string
}

export type ShopifyReadinessAuditChecklistResultSummary = ShopifyReadinessAuditChecklistItemSummary & {
  status: string
  evidence: string
  notes: string
}

export type ShopifyReadinessAuditAnswerResultSummary = {
  queryId: string
  surface: string | null
  tierProfile: string | null
  expectedBehavior: string | null
  passed: boolean
  httpStatus: number
  failureCategory: string | null
  answerLength: number
  answerPreview: string | null
  checks: Record<string, boolean>
  forbiddenHits: string[]
  missingRequiredConcepts: string[]
  unsafeActionExecutionHits: string[]
}

export type ShopifyReadinessAuditEvidenceArtifactSummary = {
  name: string
  category: string
  path: string
  description: string
  status: string
}

export type ShopifyReadinessAuditQuerySummary = {
  queryId: string
  tierProfile: string
  surface: string
  query: string
  storefrontContext: Record<string, unknown>
  expectedBehavior: string
  requiredConcepts: string[]
  forbiddenClaims: string[]
  expectedDenial: boolean
  groundingRequired: boolean
}

export type ShopifyReadinessAuditDefinitionSummary = {
  suiteKey: string
  productRef: string
  displayName: string
  targetStore: string
  tierProfile: string
  artifactRoot: string
  decisionOptions: string[]
  rubric: string[]
  forbiddenInternalTerms: string[]
  checklist: ShopifyReadinessAuditChecklistItemSummary[]
  queryPack: ShopifyReadinessAuditQuerySummary[]
}

export type ShopifyReadinessAuditStateSummary = {
  definition: ShopifyReadinessAuditDefinitionSummary
  latestRun: PlatformVerificationSuiteRunSummary | null
  latestStage: PlatformVerificationSuiteStageRunSummary | null
  decision: string
  freshnessStatus: string
  evidenceCompletedAt: string | null
  blockers: string[]
  nextHandoff: string
  checklistResults: ShopifyReadinessAuditChecklistResultSummary[]
  answerResults: ShopifyReadinessAuditAnswerResultSummary[]
  evidenceArtifacts: ShopifyReadinessAuditEvidenceArtifactSummary[]
}

export type PlatformRailwayServiceDiscoverySummary = {
  available: boolean
  summaryMessage: string
  publicHost: string | null
  projectId: string | null
  projectName: string | null
  environmentId: string | null
  environmentName: string | null
  serviceId: string | null
  serviceName: string | null
  domain: string | null
  latestDeploymentId: string | null
  latestDeploymentStatus: string | null
  latestDeploymentUrl: string | null
  latestDeploymentStaticUrl: string | null
  latestDeploymentCreatedAt: string | null
  rootDirectory: string | null
  dockerfilePath: string | null
  healthcheckPath: string | null
  upstreamUrl: string | null
  sourceRepo: string | null
  sourceImage: string | null
  triggerRepository: string | null
  triggerBranch: string | null
}

export type PlatformRailwayLogsResponse = {
  source: string
  available: boolean
  message: string
  projectId: string | null
  environmentId: string | null
  serviceId: string | null
  serviceName: string | null
  railwayDeploymentId: string | null
  requestedLimit: number
  filter: string | null
  startDate: string | null
  endDate: string | null
  queriedAt: string
  entries: RailwayLogEntrySummary[]
}

export type PlatformDiagnosticsSummary = {
  name: string
  stage: string
  currentPhase: string
  publicBaseUrl: string
  provisioningMode: string
  workspaceId: string
  repository: string
  branch: string
  summaryMessage: string
  railwayPreflight: RailwayPreflightSummary | null
  railwayPreflightError: string | null
  railwayService: PlatformRailwayServiceDiscoverySummary
  recentHostedVerificationRuns: DeploymentHostedVerificationRunSummary[]
}

export type PlatformCoreServiceSummary = {
  serviceRef: string
  displayName: string
  serviceKind: string | null
  managementMode: string
  targetProfileId: string | null
  providerResourceUuid: string | null
  publicBaseUrl: string | null
  healthPath: string | null
  healthUrl: string | null
  status: string
  observedStatus: string | null
  message: string
  observedAt: string
  details: Record<string, unknown>
}

export type PlatformCoreServiceActionSummary = {
  serviceRef: string
  displayName: string
  action: string
  status: string
  message: string
  deploymentUuid: string | null
  targetProfileId: string | null
  providerResourceUuid: string | null
  requestedAt: string
  details: Record<string, unknown>
}

export type DraftValidationIssue = {
  severity: string
  section: string
  code: string
  path: string
  message: string
}

export type DraftValidationResponse = {
  draftId: string
  deploymentId: string
  publishReady: boolean
  errorCount: number
  warningCount: number
  validatedAt: string
  issues: DraftValidationIssue[]
}

export type PlatformSecretSummary = {
  name: string
  displayName: string
  description: string
  required: boolean
  present: boolean
  source: string
  updatedAt: string | null
}

export type PlatformDeploymentOverrideSecretSummary = {
  name: string
  displayName: string
  secretPurpose: string
  deploymentId: string | null
  scopeType: string | null
  ownerType: string | null
  cleanupPolicy: string | null
  present: boolean
  bindingCount: number
  updatedAt: string | null
}

export type DeploymentProviderSecretBindingSummary = {
  id: string
  deploymentId: string
  secretPurpose: string
  displayName: string
  bindingMode: string
  secretName: string | null
  secondarySecretName: string | null
  effectiveResolution: DeploymentSecretResolutionSummary | null
  createdAt: string | null
  updatedAt: string | null
}

export type DeploymentProviderSecretBindingCatalogSummary = {
  deploymentId: string
  supportedPurposes: string[]
  availableOverrideSecrets: PlatformDeploymentOverrideSecretSummary[]
  bindings: DeploymentProviderSecretBindingSummary[]
}

export type CustomerDeploymentSecret = {
  name: string
  label: string
  purpose: string
  present: boolean
  bindingCount: number
  updatedAt: string | null
}

export type CustomerDeploymentSecretCatalogue = {
  deploymentId: string
  purposes: { id: string; label: string; paired: boolean }[]
  secrets: CustomerDeploymentSecret[]
}

export type PlatformAuthSessionSummary = {
  enabled: boolean
  headerName: string
  authenticated: boolean
  actorId: string | null
  displayName: string | null
  role: string | null
  authenticationMode: string | null
  sessionAuthEnabled: boolean
  apiKeyAuthEnabled: boolean
  canManageUsers: boolean
  canManageUserDirectory: boolean
  canManageCustomers: boolean
  canCreateCustomers: boolean
  canManageSecrets: boolean
  canOperateDeployments: boolean
  customerId: string | null
  customerName: string | null
  customerSlug: string | null
}

export type DeploymentListViewPreferences = {
  showArchived: boolean
  searchTerm: string
  healthFilter: string
  roleFilter: string
  templateFilter: string
}

export type DeploymentWorkspacePreferences = {
  lastDeploymentId: string | null
  lastSection: string | null
}

export type DeploymentActivityViewPreferences = {
  categoryFilter: string
  actorRoleFilter: string
  searchTerm: string
}

export type DeploymentApprovalsViewPreferences = {
  statusFilter: string
  operationFilter: string
  mineOnly: boolean
  searchTerm: string
}

export type DeploymentRevisionsViewPreferences = {
  searchTerm: string
  versionStatusFilter: string
  releaseStatusFilter: string
  reindexFilter: string
}

export type PlatformUserPreferences = {
  deploymentListView: DeploymentListViewPreferences
  deploymentWorkspace: DeploymentWorkspacePreferences
  deploymentActivityView: DeploymentActivityViewPreferences
  deploymentApprovalsView: DeploymentApprovalsViewPreferences
  deploymentRevisionsView: DeploymentRevisionsViewPreferences
}

export type UpdatePlatformUserPreferencesRequest = {
  deploymentListView?: DeploymentListViewPreferences
  deploymentWorkspace?: DeploymentWorkspacePreferences
  deploymentActivityView?: DeploymentActivityViewPreferences
  deploymentApprovalsView?: DeploymentApprovalsViewPreferences
  deploymentRevisionsView?: DeploymentRevisionsViewPreferences
}

export type PlatformUserSummary = {
  id: string
  email: string
  displayName: string
  role: string
  customerId: string | null
  customerName: string | null
  customerSlug: string | null
  status: string
  lastLoginAt: string | null
  createdAt: string
  updatedAt: string
}

export type PlatformUserDeploymentAccessSummary = {
  assignmentId: string
  deploymentId: string
  deploymentName: string
  deploymentEnvironment: string
  deploymentStatus: string
  assignmentRole: string
  createdAt: string
  updatedAt: string
}

export type PlatformUserAccessSummary = PlatformUserSummary & {
  assignmentCount: number
  adminAssignmentCount: number
  editorAssignmentCount: number
  operatorAssignmentCount: number
  viewerAssignmentCount: number
  selectedDeploymentAssignment: PlatformUserDeploymentAccessSummary | null
  assignedDeployments: PlatformUserDeploymentAccessSummary[]
}

export type PlatformTenantSummary = {
  id: string
  customerId: string
  customerName: string
  name: string
  slug: string
  description: string | null
  status: string
  platformManaged: boolean
  boundDeploymentId: string | null
  boundDeploymentName: string | null
  boundDeploymentEnvironment: string | null
  sharedVector: PlatformTenantSharedVectorSummary | null
  createdAt: string
  updatedAt: string
}

export type PlatformTenantSharedVectorSummary = {
  activeHandleCount: number
  historicalHandleCount: number
  latestStatus: string
  latestVectorStrategy: string | null
  latestScopeType: string | null
  latestScopePattern: string | null
  latestUpdatedAt: string | null
  cleanupReadinessStatus: string
  cleanupReadinessMessage: string
  latestSummary: string
}

export type PlatformTenantSharedVectorHandleSummary = {
  id: string
  resourceStatus: string
  vendor: string
  vectorStrategy: string
  vectorProvisioningMode: string
  vectorStoragePosture: string
  scopeType: string
  rootResourceLabel: string | null
  rootResourceValue: string | null
  scopePrefix: string | null
  tenantHandle: string | null
  scopePattern: string | null
  lifecycleOwner: string | null
  deploymentId: string | null
  deploymentVersionId: string | null
  deploymentReleaseId: string | null
  summaryStatus: string | null
  summaryMessage: string | null
  createdAt: string
  updatedAt: string
  cleanupEligible: boolean
}

export type PurgePlatformTenantSharedVectorHandlesRequest = {
  handleIds?: string[]
  purgeAllDetached?: boolean
  providerDeleteConfirmed?: boolean
  confirmationText?: string
  reason?: string
}

export type PurgePlatformTenantSharedVectorHandlesSummary = {
  tenantId: string
  tenantName: string
  purgedCount: number
  remainingHistoricalHandleCount: number
  status: string
  message: string
}

export type PlatformConsumerSummary = {
  consumerId: string
  customerId: string
  displayName: string
  description: string | null
  status: string
  boundDeploymentId: string | null
  boundDeploymentName: string | null
  boundDeploymentEnvironment: string | null
  boundDeploymentStatus: string | null
  boundReleaseId: string | null
  boundReleaseStatus: string | null
  boundTargetProfileId: string | null
  bindingRevision: number
  lastBoundAt: string | null
  createdAt: string
  updatedAt: string
}

export type PlatformConsumerBindingHistorySummary = {
  consumerId: string
  customerId: string
  fromDeploymentId: string | null
  fromDeploymentName: string | null
  toDeploymentId: string | null
  toDeploymentName: string | null
  reason: string | null
  actorId: string
  actorRole: string
  createdAt: string
  fromReleaseId: string | null
  toReleaseId: string | null
  fromTargetProfileId: string | null
  toTargetProfileId: string | null
  fromBindingRevision: number | null
  toBindingRevision: number | null
  operationKey: string | null
}

export type PlatformCustomerSummary = {
  id: string
  name: string
  slug: string
  description: string | null
  status: string
  platformManaged: boolean
  tenantCount: number
  deploymentCount: number
  consumerCount: number
  createdAt: string
  updatedAt: string
  tenants: PlatformTenantSummary[]
  consumers: PlatformConsumerSummary[]
}

export type AIWorkspaceReadinessCheck = {
  code: string
  status: 'PASSED' | 'BLOCKED' | string
  message: string
}

export type AIWorkspaceInstallationSummary = {
  id: string
  installationId: string
  customerId: string
  consumerId: string | null
  displayName: string
  status: 'DRAFT' | 'ACTIVE' | 'DISABLED' | string
  experiencePackCode: string
  experiencePackVersion: string
  connectionMode: 'public-runtime-anonymous' | 'public-runtime-authenticated' | 'backend-mediated-private-runtime' | string
  connectionProfileCode: string
  connectionProfileVersion: string
  connectionConfiguration: Record<string, unknown>
  allowedOrigins: string[]
  configuration: Record<string, any>
  deliveryMode: 'embedded' | 'standalone' | string
  appSlug: string | null
  appUrl: string | null
  interactionPolicy: 'public' | 'login-required' | 'public-with-protected-capabilities' | string
  authProfileCode: string
  authProfileVersion: string
  authConfiguration: Record<string, any>
  domains: Array<{
    hostname: string
    url: string
    type: string
    status: string
    dnsRecordName: string
    dnsRecordValue: string
    routingRecordName: string | null
    routingRecordValue: string | null
    lastVerificationError: string | null
    verifiedAt: string | null
  }>
  deploymentId: string | null
  releaseId: string | null
  assignmentRevision: string | null
  ready: boolean
  readinessChecks: AIWorkspaceReadinessCheck[]
  rowVersion: number
  createdAt: string
  updatedAt: string
  activatedAt: string | null
  disabledAt: string | null
}

export type AIWorkspaceReadinessSummary = {
  ready: boolean
  installationId: string
  connectionMode: string
  consumerId: string | null
  deploymentId: string | null
  releaseId: string | null
  runtimeBaseUrl: string | null
  assignmentRevision: string | null
  checks: AIWorkspaceReadinessCheck[]
}

export type AIWorkspaceCatalogSummary = {
  assetsReady: boolean
  assetStatus: string
  experiencePacks: Array<{
    code: string
    version: string
    name: string
    configurationSchemaVersion: string
    enabled: boolean
  }>
  connectionProfiles: Array<{
    code: string
    version: string
    name: string
    mode: string
    handler: string
    configurationSchemaVersion: string
    enabled: boolean
    availabilityMessage: string
  }>
  authenticationProfiles: Array<{
    code: string
    version: string
    name: string
    configurationSchemaVersion: string
    enabled: boolean
  }>
}

export type SaveAIWorkspaceInstallationRequest = {
  consumerId: string
  displayName: string
  experiencePackCode: string
  experiencePackVersion: string
  connectionMode: string
  connectionProfileCode: string
  connectionProfileVersion: string
  connectionConfiguration: Record<string, unknown>
  allowedOrigins: string[]
  configuration: Record<string, unknown>
  deliveryMode: string
  appSlug?: string
  customDomains: string[]
  interactionPolicy: string
  authProfileCode: string
  authProfileVersion: string
  authConfiguration: Record<string, unknown>
  rowVersion?: number
}

export type PlatformLoginRequest = {
  email: string
  password: string
}

export type PlatformAuditEventSummary = {
  id: string
  actorId: string
  actorRole: string
  action: string
  targetType: string
  targetId: string
  details: unknown
  createdAt: string
}

export type RailwayLogAttributeSummary = {
  key: string | null
  value: string | null
}

export type RailwayLogTagsSummary = {
  deploymentId: string | null
  deploymentInstanceId: string | null
  environmentId: string | null
  projectId: string | null
  serviceId: string | null
  snapshotId: string | null
}

export type RailwayLogEntrySummary = {
  timestamp: string | null
  severity: string | null
  message: string | null
  tags: RailwayLogTagsSummary | null
  attributes: RailwayLogAttributeSummary[]
}

export type DeploymentRailwayLogsResponse = {
  deploymentId: string
  releaseId: string | null
  deploymentVersionId: string | null
  releaseStatus: string | null
  provisioningTarget: string | null
  service: string
  source: string
  available: boolean
  message: string
  projectId: string | null
  environmentId: string | null
  serviceId: string | null
  serviceName: string | null
  railwayDeploymentId: string | null
  requestedLimit: number
  filter: string | null
  startDate: string | null
  endDate: string | null
  queriedAt: string
  entries: RailwayLogEntrySummary[]
}

export type CreateDeploymentRequest = {
  name: string
  environment: string
  templateId: string
  curatedModuleId: string
  vectorProvisioningMode: string
  customerId?: string
  tenantId?: string
  behaviorType: string
}

export type UpdateDeploymentTenantBindingRequest = {
  customerId?: string
  tenantId?: string
}

export type PreviewDeploymentTenantMigrationRequest = {
  customerId?: string
  tenantId?: string
  proposedDeploymentName?: string
  proposedEnvironmentName?: string
}

export type CreateDeploymentTenantMigrationRequest = {
  customerId?: string
  tenantId?: string
  proposedDeploymentName?: string
  proposedEnvironmentName?: string
  reason: string
}

export type DeploymentTenantMigrationPreviewSummary = {
  sourceDeploymentId: string
  sourceDeploymentName: string
  sourceEnvironmentName: string
  sourceCustomerId: string
  sourceCustomerName: string
  sourceTenantId: string
  sourceTenantName: string
  targetCustomerId: string
  targetCustomerName: string
  targetTenantId: string | null
  targetTenantName: string | null
  autoCreatesTenant: boolean
  proposedDeploymentName: string
  proposedEnvironmentName: string
  publishedVersionCount: number
  releaseCount: number
  sourceConfigStrategy: string
  sharedVectorScopePresent: boolean
  sharedVectorStatus: string
  sharedVectorMessage: string
  rollbackPosture: string
  status: string
  message: string
}

export type DeploymentTenantMigrationExecutionSummary = {
  sourceDeploymentId: string
  deploymentId: string
  deploymentName: string
  environmentName: string
  customerId: string
  customerName: string
  tenantId: string
  tenantName: string
  autoCreatedTenant: boolean
  status: string
  message: string
}

export type UpdateDeploymentSourceRequest = {
  repository?: string
  branch?: string
}

export type UpdateDeploymentGuardrailsRequest = {
  approvalRequiredForApply: boolean
  approvalRequiredForDelete: boolean
}

export type UpdateDeploymentDraftRequest = {
  actionsConfig?: unknown
  entityConfig?: unknown
  routingConfig?: unknown
  providerConfig?: unknown
  securityConfig?: unknown
  promptConfig?: unknown
  knowledgeSourceConfig?: unknown
  shellConfig?: unknown
  marketplaceDatasetConfig?: unknown
  behaviorConfig?: unknown
}

export type UpdateDeploymentCuratedModuleRequest = {
  curatedModuleId: string
}

export type CreateDeploymentPromptRevisionRequest = {
  revisionLabel?: string
  revisionSummary?: string
}

function resolveApiBaseUrl(): string {
  if (typeof window !== 'undefined') {
    const runtimeValue = window.__PLATFORM_RUNTIME_CONFIG__?.apiBaseUrl?.trim()
    if (runtimeValue) {
      return runtimeValue
    }
  }
  return import.meta.env.VITE_PLATFORM_API_BASE_URL ?? 'http://localhost:8088'
}

const apiBaseUrl = resolveApiBaseUrl()
const requestTimeoutMs = 30_000
let platformApiKey = ''
let platformAccessTokenProvider: (() => Promise<string | null>) | null = null

export function setPlatformAccessTokenProvider(provider: (() => Promise<string | null>) | null) {
  platformAccessTokenProvider = provider
}

type PlatformCredentialPolicy = 'default' | 'local' | 'none' | 'browser-bound'

export async function platformCredentials(path: string, apiKey: string, policy: PlatformCredentialPolicy = 'default'): Promise<{ credentials: RequestCredentials; headers: Record<string, string> }> {
  if (!path.startsWith('/api/') || path.startsWith('//') || path.includes('://')) throw new Error('Only first-party Platform API paths are accepted.')
  const browserBound = policy === 'browser-bound'
  if (browserBound && !/^\/api\/deployments\/[^/?]+\/mcp-connections\/[^/?]+\/authorize(?:\?[^#]*)?$/.test(path)) {
    throw new Error('Browser-bound credentials are limited to MCP connection authorization.')
  }
  const customerAuthentication = policy === 'default' || browserBound
  const token = customerAuthentication ? await platformAccessTokenProvider?.() : null
  if (customerAuthentication && platformAccessTokenProvider && !token) throw new Error('Customer session expired. Please sign in again.')
  if (policy === 'none') return { credentials: 'omit', headers: {} }
  if (token) return { credentials: browserBound ? 'include' : 'omit', headers: { Authorization: `Bearer ${token}` } }
  return { credentials: 'include', headers: customerAuthentication && apiKey ? { 'X-PLATFORM-API-KEY': apiKey } : {} }
}

export class PlatformApiError extends Error {
  status: number
  errorCode: string | null
  responseRejected: boolean

  constructor(status: number, message: string, errorCode: string | null = null, responseRejected = false) {
    super(message)
    this.status = status
    this.errorCode = errorCode
    this.responseRejected = responseRejected
  }
}

export function getStoredPlatformApiKey(): string {
  return platformApiKey
}

export function getPlatformApiBaseUrl(): string {
  return apiBaseUrl
}

export function setStoredPlatformApiKey(value: string) {
  setPlatformAccessTokenProvider(null)
  platformApiKey = value.trim()
}

export function clearStoredPlatformApiKey() {
  platformApiKey = ''
}

async function request<T>(path: string, init?: RequestInit, policy: PlatformCredentialPolicy = 'default', decode?: (source: string) => unknown, options?: { timeoutMs?: number }): Promise<T> {
  init?.signal?.throwIfAborted()
  const timeoutMs = options?.timeoutMs ?? requestTimeoutMs
  if (!Number.isInteger(timeoutMs) || timeoutMs < 1 || timeoutMs > 90_000) throw new Error('Platform request timeout must be between 1 and 90000 milliseconds.')
  const apiKey = getStoredPlatformApiKey()
  const credential = await platformCredentials(path, apiKey, policy)
  // Account switches may cancel a command while its credentials are resolving.
  init?.signal?.throwIfAborted()
  const baseHeaders: HeadersInit = {
    'Content-Type': 'application/json',
    ...credential.headers,
  }
  const timeoutController = new AbortController()
  const timeoutHandle = globalThis.setTimeout(() => timeoutController.abort(), timeoutMs)
  if (init?.signal) {
    init.signal.addEventListener('abort', () => timeoutController.abort(), { once: true })
  }

  let response: Response
  try {
    response = await fetch(`${apiBaseUrl}${path}`, {
      ...init,
      credentials: credential.credentials,
      redirect: 'error',
      headers: {
        ...baseHeaders,
        ...(init?.headers ?? {}),
      },
      signal: timeoutController.signal,
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw new PlatformApiError(408, 'Request timed out.')
    }
    throw error
  } finally {
    globalThis.clearTimeout(timeoutHandle)
  }

  if (!response.ok) {
    const contentType = response.headers.get('content-type') ?? ''

    if (contentType.includes('application/json')) {
      const payload = (await response.json()) as { message?: string; error?: string; errorCode?: unknown; success?: unknown }
      throw new PlatformApiError(
        response.status,
        payload.message ?? payload.error ?? `Request failed with status ${response.status}`,
        typeof payload.errorCode === 'string' && /^[A-Z][A-Z0-9_]{0,127}$/.test(payload.errorCode) ? payload.errorCode : null,
        payload.success === false,
      )
    }

    const message = await response.text()
    throw new PlatformApiError(response.status, message || `Request failed with status ${response.status}`)
  }

  if (response.status === 204) {
    return undefined as T
  }

  const contentType = response.headers.get('content-type') ?? ''
  if (!contentType.includes('application/json')) {
    return undefined as T
  }

  return decode ? decode(await response.text()) as T : response.json() as Promise<T>
}

export { request as platformRequest }

export function fetchPlatformAuthSession() {
  return request<PlatformAuthSessionSummary>('/api/platform/auth/session')
}

export function fetchCustomerAuthConfig() {
  return request<CustomerAuthConfig>('/api/platform/auth/customer-config', undefined, 'none')
}

export function fetchInstallation() {
  return request<InstallationSummary>('/api/platform/installation', undefined, 'none')
}

export function linkCustomerSupabaseIdentity(accessToken: string) {
  return request<void>('/api/platform/auth/customer-link', { method: 'POST', body: JSON.stringify({ accessToken }) }, 'local')
}

export type RecoveredCustomerSession = { accessToken: string; refreshToken: string; expiresAt: number; userId: string }

export function recoverCustomerAccount(tokenHash: string, email: string) {
  return request<RecoveredCustomerSession>('/api/platform/auth/customer-recovery', {
    method: 'POST', body: JSON.stringify({ tokenHash, email }),
  }, 'none')
}

export type CustomerOnboardingSummary = {
  status: 'CREATE_WORKSPACE' | 'READY' | 'LINK_REQUIRED' | 'REGISTRATION_CLOSED'
  customerId: string | null
  workspaceName: string | null
}

export function fetchCustomerOnboarding() {
  return request<CustomerOnboardingSummary>('/api/platform/auth/customer-onboarding')
}

export function createCustomerWorkspace(payload: { workspaceName: string; displayName: string }) {
  return request<CustomerOnboardingSummary>('/api/platform/auth/customer-onboarding', {
    method: 'POST', body: JSON.stringify(payload),
  })
}

export function enrollPublicCustomerTemplates() {
  return request<void>('/api/customer-self-service/enrollment', { method: 'POST' })
}

export function loginToPlatform(payload: PlatformLoginRequest) {
  return request<PlatformAuthSessionSummary>('/api/platform/auth/login', {
    method: 'POST',
    body: JSON.stringify(payload),
  }, 'local')
}

export function logoutFromPlatform(policy: 'local' | 'default' = 'local') {
  return request<PlatformAuthSessionSummary>('/api/platform/auth/logout', {
    method: 'POST',
  }, policy)
}

export function logoutCustomerFromPlatform(accessToken: string) {
  if (!accessToken) throw new Error('A verified customer session is required.')
  return request<PlatformAuthSessionSummary>('/api/platform/auth/logout', {
    method: 'POST', headers: { Authorization: `Bearer ${accessToken}` },
  }, 'none')
}

export function fetchPlatformUserPreferences() {
  return request<PlatformUserPreferences>('/api/platform/preferences')
}

export function updatePlatformUserPreferences(payload: UpdatePlatformUserPreferencesRequest) {
  return request<PlatformUserPreferences>('/api/platform/preferences', {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function fetchPlatformAuditEvents() {
  return request<PlatformAuditEventSummary[]>('/api/platform/audit-events')
}

export function fetchDeploymentActivity(deploymentId: string, limit = 100) {
  return request<PlatformAuditEventSummary[]>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/activity?limit=${limit}`,
  )
}

export function fetchDeploymentTemplates() {
  return request<DeploymentTemplateSummary[]>('/api/deployment-templates')
}

export function fetchDeploymentBehaviors() {
  return request<DeploymentBehaviorSummary[]>('/api/deployment-behaviors')
}

export function fetchDeploymentBehaviorReadiness(behaviorType?: string, templatePluginId?: string) {
  const params = new URLSearchParams()
  if (behaviorType) params.set('behaviorType', behaviorType)
  if (templatePluginId) params.set('templatePluginId', templatePluginId)
  const query = params.toString()
  return request<DeploymentBehaviorReadinessSummary[]>(
    `/api/deployment-behavior-readiness${query ? `?${query}` : ''}`,
  )
}

export function evaluateDeploymentBehaviorReadiness(
  deploymentId: string,
  payload: {
    releaseId: string
    behaviorProofs: Array<{
      verificationPackId: string
      status: 'PASSED'
      evidenceRef: string
      passedChecks: string[]
    }>
    expiresAt?: string
  },
) {
  return request<DeploymentBehaviorReadinessSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-readiness/evaluate`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function approveDeploymentBehaviorReadiness(
  candidateId: string,
  payload: {
    evidence: Array<{
      area: string
      status: 'PASSED'
      evidenceRef: string
      summary: string
    }>
    approvalNote: string
    expiresAt?: string
  },
) {
  return request<DeploymentBehaviorReadinessSummary>(
    `/api/deployment-behavior-readiness/${encodeURIComponent(candidateId)}/approve`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function withdrawDeploymentBehaviorReadiness(candidateId: string, reason: string) {
  return request<DeploymentBehaviorReadinessSummary>(
    `/api/deployment-behavior-readiness/${encodeURIComponent(candidateId)}/withdraw`,
    { method: 'POST', body: JSON.stringify({ reason }) },
  )
}

export function fetchDeploymentExecutionExtensions() {
  return request<DeploymentExecutionExtensionSummary[]>('/api/deployment-execution-extensions')
}

export function fetchDeploymentCuratedModules() {
  return request<DeploymentCuratedModuleSummary[]>('/api/deployment-curated-modules')
}

export function fetchDeployments() {
  return request<DeploymentSummary[]>('/api/deployments?includeArchived=false')
}

export function fetchDeploymentsByArchiveState(includeArchived = false) {
  return request<DeploymentSummary[]>(`/api/deployments?includeArchived=${includeArchived}`)
}

export function fetchDeploymentOverviews(includeArchived = false) {
  return request<DeploymentOverviewSummary[]>(`/api/deployments/overview?includeArchived=${includeArchived}`)
}

export function createDeployment(payload: CreateDeploymentRequest) {
  return request<DeploymentSummary>('/api/deployments', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function updateDeploymentTenantBinding(
  deploymentId: string,
  payload: UpdateDeploymentTenantBindingRequest,
) {
  return request<DeploymentOverviewSummary>(`/api/deployments/${deploymentId}/tenant-binding`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function previewDeploymentTenantMigration(
  deploymentId: string,
  payload: PreviewDeploymentTenantMigrationRequest,
) {
  return request<DeploymentTenantMigrationPreviewSummary>(`/api/deployments/${deploymentId}/tenant-migration-preview`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function createDeploymentTenantMigration(
  deploymentId: string,
  payload: CreateDeploymentTenantMigrationRequest,
) {
  return request<DeploymentTenantMigrationExecutionSummary>(`/api/deployments/${deploymentId}/tenant-migrations`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function archiveDeployment(deploymentId: string) {
  return request<DeploymentOverviewSummary>(`/api/deployments/${deploymentId}/archive`, {
    method: 'POST',
  })
}

export function restoreDeployment(deploymentId: string) {
  return request<DeploymentOverviewSummary>(`/api/deployments/${deploymentId}/restore`, {
    method: 'POST',
  })
}

export function deleteDeployment(deploymentId: string, payload?: DeleteDeploymentRequest) {
  return request<DeploymentDeletionOperationSummary>(`/api/deployments/${deploymentId}`, {
    method: 'DELETE',
    body: payload ? JSON.stringify(payload) : undefined,
  })
}

export function deleteDeploymentWithApproval(deploymentId: string, approvalId?: string) {
  return deleteDeployment(deploymentId, { approvalId })
}

export function fetchDeploymentDeletionNotifications(status?: string, limit = 100) {
  const params = new URLSearchParams()
  if (status && status.trim().length > 0) {
    params.set('status', status)
  }
  params.set('limit', String(limit))
  return request<DeploymentDeletionOperationSummary[]>(
    `/api/platform/notifications/deployment-deletions?${params.toString()}`,
  )
}

export function fetchDeploymentDeletionNotification(operationId: string) {
  return request<DeploymentDeletionOperationSummary>(
    `/api/platform/notifications/deployment-deletions/${encodeURIComponent(operationId)}`,
  )
}

export function retriggerRunningDeploymentDeletionOperation(operationId: string) {
  return request<DeploymentDeletionOperationSummary>(
    `/api/platform/notifications/deployment-deletions/${encodeURIComponent(operationId)}/retrigger-cleanup`,
    {
      method: 'POST',
    },
  )
}

export function updateDeploymentSource(deploymentId: string, payload: UpdateDeploymentSourceRequest) {
  return request<DeploymentOverviewSummary>(`/api/deployments/${deploymentId}/source`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function updateDeploymentGuardrails(deploymentId: string, payload: UpdateDeploymentGuardrailsRequest) {
  return request<DeploymentOverviewSummary>(`/api/deployments/${deploymentId}/guardrails`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentDraft(deploymentId: string) {
  return request<DeploymentDraftResponse>(`/api/deployments/${deploymentId}/draft`, undefined, 'default', parseExactJson)
}

export function fetchWorkflowActions(deploymentId: string) {
  return request<{ deploymentId: string; readActions: string[]; writeActions: string[] }>(`/api/deployments/${encodeURIComponent(deploymentId)}/workflow-actions`)
}

export function fetchDeploymentWorkspace(deploymentId: string) {
  return request<DeploymentWorkspaceSummary>(`/api/deployments/${deploymentId}/workspace`)
}

export function fetchDeploymentWebhookOverview(deploymentId: string, limit = 50) {
  return request<DeploymentWebhookOverviewSummary>(
    `/api/deployments/${deploymentId}/webhooks/overview?limit=${encodeURIComponent(String(limit))}`,
  )
}

export function retryDeploymentWebhookDelivery(deploymentId: string, deliveryId: string) {
  return request<DeploymentWebhookRetrySummary>(
    `/api/deployments/${deploymentId}/webhooks/deliveries/${encodeURIComponent(deliveryId)}/retry`,
    {
      method: 'POST',
    },
  )
}

export function fetchDeploymentHumanReviewInbox(deploymentId: string, targetProfileId: string, limit = 100) {
  return request<DeploymentHumanReviewTask[]>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/human-reviews?targetProfileId=${encodeURIComponent(targetProfileId)}&limit=${limit}`,
  )
}

export function fetchDeploymentHumanReviewDetail(deploymentId: string, targetProfileId: string, taskId: string) {
  return request<DeploymentHumanReviewTaskDetail>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/human-reviews/${encodeURIComponent(taskId)}?targetProfileId=${encodeURIComponent(targetProfileId)}`,
  )
}

export function decideDeploymentHumanReview(
  deploymentId: string,
  targetProfileId: string,
  taskId: string,
  payload: { decision: 'APPROVE' | 'REJECT'; expectedVersion: number; decisionId: string },
) {
  return request<DeploymentHumanReviewDecisionResult>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/human-reviews/${encodeURIComponent(taskId)}/decisions?targetProfileId=${encodeURIComponent(targetProfileId)}`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function submitDeploymentAgenticExecution(
  deploymentId: string,
  payload: { question: string; idempotencyKey?: string },
) {
  return request<DeploymentAgenticExecution>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/agentic/executions`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchDeploymentAgenticExecution(deploymentId: string, executionId: string) {
  return request<DeploymentAgenticExecution>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/agentic/executions/${encodeURIComponent(executionId)}`,
  )
}

export function cancelDeploymentAgenticExecution(deploymentId: string, executionId: string) {
  return request<DeploymentAgenticExecution>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/agentic/executions/${encodeURIComponent(executionId)}/cancel`,
    { method: 'POST' },
  )
}

export function replayDeploymentAgenticExecution(
  deploymentId: string,
  executionId: string,
  payload: { question: string; idempotencyKey?: string },
) {
  return request<DeploymentAgenticExecution>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/agentic/executions/${encodeURIComponent(executionId)}/replay`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function triggerDeploymentSmartBrain(
  deploymentId: string,
  triggerCode: string,
  payload: { idempotencyKey?: string; cloudEvent: unknown },
) {
  return request<DeploymentSmartBrainOperation>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/smart-brain/triggers/${encodeURIComponent(triggerCode)}`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchDeploymentSmartBrainOperation(deploymentId: string, operationId: string) {
  return request<DeploymentSmartBrainOperation>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/smart-brain/operations/${encodeURIComponent(operationId)}`,
  )
}

export function cancelDeploymentSmartBrainOperation(deploymentId: string, operationId: string) {
  return request<DeploymentSmartBrainOperation>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/smart-brain/operations/${encodeURIComponent(operationId)}/cancel`,
    { method: 'POST' },
  )
}

export function replayDeploymentSmartBrainOperation(deploymentId: string, operationId: string) {
  return request<DeploymentSmartBrainOperation>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/behavior-operations/smart-brain/operations/${encodeURIComponent(operationId)}/replay`,
    { method: 'POST' },
  )
}

export function fetchMarketplacePlugins(customerId?: string | null) {
  const params = new URLSearchParams({ includeDemo: 'true' })
  if (customerId) params.set('customerId', customerId)
  return request<MarketplacePluginSummary[]>(`/api/marketplace/plugins?${params}`)
}

export function fetchMarketplacePlugin(pluginId: string, customerId?: string | null) {
  return request<MarketplacePluginDetailSummary>(`/api/marketplace/plugins/${encodeURIComponent(pluginId)}${customerId ? `?customerId=${encodeURIComponent(customerId)}` : ''}`, undefined, 'default', parseExactJson)
}

export function fetchMarketplacePluginVersion(pluginId: string, version: string, customerId?: string | null) {
  return request<MarketplacePluginVersionSummary>(
    `/api/marketplace/plugins/${encodeURIComponent(pluginId)}/versions/${encodeURIComponent(version)}${customerId ? `?customerId=${encodeURIComponent(customerId)}` : ''}`, undefined, 'default', parseExactJson,
  )
}

export function fetchMarketplaceCategories() {
  return request<MarketplaceCategorySummary[]>('/api/marketplace/categories')
}

export function fetchMarketplacePublishers() {
  return request<MarketplacePublisherSummary[]>('/api/marketplace/publishers')
}

export function fetchMarketplacePublisher(publisherId: string) {
  return request<MarketplacePublisherDetailSummary>(`/api/marketplace/publishers/${encodeURIComponent(publisherId)}`)
}

export function fetchMarketplaceInferenceServices() {
  return request<PlatformManagedInferenceServiceSummary[]>('/api/marketplace/inference-services')
}

export function fetchMarketplaceInferenceService(serviceRef: string) {
  return request<PlatformManagedInferenceServiceSummary>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}`,
  )
}

export function fetchMarketplaceInferenceServiceDependents(serviceRef: string) {
  return request<PlatformManagedInferenceDependentDeploymentSummary[]>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/dependents`,
  )
}

export function fetchMarketplaceInferenceServiceActivity(serviceRef: string) {
  return request<PlatformAuditEventSummary[]>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/activity`,
  )
}

export function fetchMarketplaceInferenceServiceHealth(serviceRef: string) {
  return request<PlatformManagedInferenceHealthSummary>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/health`,
  )
}

export function reconcileMarketplaceInferenceService(serviceRef: string) {
  return request<PlatformManagedInferenceServiceSummary>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/reconcile`,
    {
      method: 'POST',
    },
  )
}

export function scaleMarketplaceInferenceService(
  serviceRef: string,
  payload: UpdatePlatformManagedInferenceServiceScaleRequest,
) {
  return request<PlatformManagedInferenceServiceSummary>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/scale`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function restartMarketplaceInferenceService(serviceRef: string) {
  return request<PlatformManagedInferenceServiceSummary>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/restart`,
    {
      method: 'POST',
    },
  )
}

export function forceRecreateMarketplaceInferenceService(serviceRef: string) {
  return request<PlatformManagedInferenceServiceSummary>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/force-recreate`,
    {
      method: 'POST',
    },
  )
}

export function rotateMarketplaceInferenceServiceSecret(
  serviceRef: string,
  payload: RotatePlatformManagedInferenceServiceSecretRequest,
) {
  return request<PlatformManagedInferenceServiceSummary>(
    `/api/marketplace/inference-services/${encodeURIComponent(serviceRef)}/rotate-secret`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function fetchProductServices() {
  return request<PlatformManagedProductServiceSummary[]>('/api/product-services')
}

export function createProductService(payload: CreatePlatformManagedProductServiceRequest) {
  return request<PlatformManagedProductServiceSummary>('/api/product-services', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchProductService(serviceRef: string) {
  return request<PlatformManagedProductServiceSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}`)
}

export function fetchProductServiceDependents(serviceRef: string) {
  return request<ShopifyStoreConnectionSummary[]>(`/api/product-services/${encodeURIComponent(serviceRef)}/dependents`)
}

export function fetchProductServiceActivity(serviceRef: string) {
  return request<PlatformAuditEventSummary[]>(`/api/product-services/${encodeURIComponent(serviceRef)}/activity`)
}

export function fetchProductServiceHealth(serviceRef: string) {
  return request<PlatformManagedProductServiceHealthSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/health`)
}

export function fetchProductServiceOverview(serviceRef: string) {
  return request<PlatformManagedProductServiceOverviewSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/overview`)
}

export function fetchProductServiceWebhookSubscriptions(serviceRef: string, shopDomain: string) {
  return request<PlatformManagedProductServiceWebhookSubscriptionSummary>(
    `/api/product-services/${encodeURIComponent(serviceRef)}/stores/${encodeURIComponent(shopDomain)}/webhook-subscriptions`,
  )
}

export function fetchProductServiceStoreBillingSummary(serviceRef: string, shopDomain: string) {
  return request<PlatformManagedProductServiceStoreBillingSummary>(
    `/api/product-services/${encodeURIComponent(serviceRef)}/stores/${encodeURIComponent(shopDomain)}/billing-summary`,
  )
}

export function fetchProductServiceStoreBinding(serviceRef: string, shopDomain: string) {
  return request<ShopifyStoreBindingInspectionSummary>(
    `/api/product-services/${encodeURIComponent(serviceRef)}/stores/${encodeURIComponent(shopDomain)}/binding`,
  )
}

export function runProductServiceStoreSourcePreflight(serviceRef: string, shopDomain: string) {
  return request<ShopifyStoreConnectionSummary>(
    `/api/product-services/${encodeURIComponent(serviceRef)}/stores/${encodeURIComponent(shopDomain)}/run-source-preflight`,
    {
      method: 'POST',
    },
  )
}

export function fetchProductServiceDeploymentHistory(serviceRef: string, limit = 10) {
  return request<PlatformManagedProductServiceDeploymentHistorySummary>(
    `/api/product-services/${encodeURIComponent(serviceRef)}/railway/deployments?limit=${encodeURIComponent(String(limit))}`,
  )
}

export function fetchProductServiceRailwayLogs(options: {
  serviceRef: string
  source?: string
  deploymentId?: string
  limit?: number
  filter?: string
}) {
  const params = new URLSearchParams()
  if (options.source) params.set('source', options.source)
  if (options.deploymentId) params.set('deploymentId', options.deploymentId)
  if (options.limit != null) params.set('limit', String(options.limit))
  if (options.filter) params.set('filter', options.filter)
  const suffix = params.toString() ? `?${params.toString()}` : ''
  return request<PlatformManagedProductServiceRailwayLogsSummary>(
    `/api/product-services/${encodeURIComponent(options.serviceRef)}/railway/logs${suffix}`,
  )
}

export function reconcileProductService(serviceRef: string) {
  return request<PlatformManagedProductServiceSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/reconcile`, {
    method: 'POST',
  })
}

export function scaleProductService(serviceRef: string, payload: UpdatePlatformManagedProductServiceScaleRequest) {
  return request<PlatformManagedProductServiceSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/scale`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function updateProductServiceRelease(
  serviceRef: string,
  payload: UpdatePlatformManagedProductServiceReleaseRequest,
) {
  return request<PlatformManagedProductServiceSummary>(
    `/api/product-services/${encodeURIComponent(serviceRef)}/release`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function updateProductServiceShopifyBillingConfig(
  serviceRef: string,
  payload: PlatformManagedProductServiceShopifyBillingConfig,
) {
  return request<PlatformManagedProductServiceSummary>(
    `/api/product-services/${encodeURIComponent(serviceRef)}/shopify-billing-config`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function restartProductService(serviceRef: string) {
  return request<PlatformManagedProductServiceSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/restart`, {
    method: 'POST',
  })
}

export function forceRecreateProductService(serviceRef: string) {
  return request<PlatformManagedProductServiceSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/force-recreate`, {
    method: 'POST',
  })
}

export function decommissionProductService(serviceRef: string) {
  return request<PlatformManagedProductServiceSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/decommission`, {
    method: 'POST',
  })
}

export function rotateProductServiceSecret(
  serviceRef: string,
  payload: RotatePlatformManagedProductServiceSecretRequest,
) {
  return request<PlatformManagedProductServiceSummary>(`/api/product-services/${encodeURIComponent(serviceRef)}/rotate-secret`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function fetchShopifyStores() {
  return request<ShopifyStoreConnectionSummary[]>('/api/shopify/stores')
}

export function fetchShopifyStore(shopDomain: string) {
  return request<ShopifyStoreConnectionSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}`)
}

export function fetchMerchantPartnerAccessRequests(shopDomain: string) {
  return request<MerchantPartnerAccessRequestSummary[]>(
    `/api/merchant/partner-access/requests?shopDomain=${encodeURIComponent(shopDomain)}`,
  )
}

export function revokeMerchantPartnerAccessRequest(
  shopDomain: string,
  requestId: string,
  payload: MerchantPartnerAccessDecisionRequest,
) {
  return request<MerchantPartnerAccessDecisionSummary>(
    `/api/merchant/partner-access/requests/${encodeURIComponent(requestId)}/revoke?shopDomain=${encodeURIComponent(shopDomain)}`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function fetchPlatformPartnerMembers() {
  return request<PlatformPartnerMemberSummary[]>('/api/platform/partners/members')
}

export function updatePlatformPartnerMember(memberId: string, payload: UpdatePartnerMemberPrivilegesRequest) {
  return request<PlatformPartnerMemberSummary>(`/api/platform/partners/members/${encodeURIComponent(memberId)}`, {
    method: 'PATCH',
    body: JSON.stringify(payload),
  })
}

export function fetchShopifyStoreBinding(shopDomain: string) {
  return request<ShopifyStoreBindingInspectionSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/binding`)
}

export function fetchShopifyStoreCustomerAccountConfig(shopDomain: string) {
  return request<ShopifyStoreCustomerAccountConfigSummary>(
    `/api/shopify/stores/${encodeURIComponent(shopDomain)}/customer-account-config`,
  )
}

export function updateShopifyStoreCustomerAccountConfig(
  shopDomain: string,
  payload: UpdateShopifyStoreCustomerAccountConfigRequest,
) {
  return request<ShopifyStoreCustomerAccountConfigSummary>(
    `/api/shopify/stores/${encodeURIComponent(shopDomain)}/customer-account-config`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function deleteShopifyStore(shopDomain: string, force = false) {
  return request<void>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}?force=${force ? 'true' : 'false'}`, {
    method: 'DELETE',
  })
}

export function upsertShopifyStore(payload: UpsertShopifyStoreConnectionRequest) {
  return request<ShopifyStoreConnectionSummary>('/api/shopify/stores', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function bootstrapShopifyStore(shopDomain: string, payload: BootstrapShopifyStoreRequest = {}) {
  return request<ShopifyStoreBootstrapSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/bootstrap`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchShopifyStoreProvisioning(shopDomain: string) {
  return request<ShopifyStoreProvisioningStatusSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/provisioning`)
}

export function fetchShopifyPackageProfiles(activeOnly = false) {
  return request<ShopifyCompanionPackageProfileSummary[]>(`/api/shopify/package-profiles?activeOnly=${activeOnly}`)
}

export function fetchShopifyPackageProfileOptions() {
  return request<ShopifyCompanionPackageProfileOptionsSummary>('/api/shopify/package-profiles/options')
}

export function fetchShopifyPackageProfile(profileKey: string) {
  return request<ShopifyCompanionPackageProfileSummary>(`/api/shopify/package-profiles/${encodeURIComponent(profileKey)}`)
}

export function upsertShopifyPackageProfile(profileKey: string, payload: UpsertShopifyCompanionPackageProfileRequest) {
  return request<ShopifyCompanionPackageProfileSummary>(`/api/shopify/package-profiles/${encodeURIComponent(profileKey)}`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function updateShopifyPackageProfileStatus(
  profileKey: string,
  payload: UpdateShopifyCompanionPackageProfileStatusRequest,
) {
  return request<ShopifyCompanionPackageProfileSummary>(`/api/shopify/package-profiles/${encodeURIComponent(profileKey)}/status`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function enqueueShopifyStoreProvisioning(shopDomain: string, payload: CreateShopifyStoreProvisioningJobRequest = {}) {
  return request<ShopifyStoreProvisioningJobSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/provisioning-jobs`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function goLiveShopifyStore(shopDomain: string) {
  return request<ShopifyStoreConnectionSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/go-live`, {
    method: 'POST',
  })
}

export function recordShopifyStoreSourcePreflight(shopDomain: string, payload: RecordShopifyStoreSourcePreflightRequest) {
  return request<ShopifyStoreConnectionSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/source-preflight`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchShopifyStoreVectorization(shopDomain: string) {
  return request<ShopifyStoreVectorizationSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization`)
}

export function fetchShopifyStoreGovernedActions(shopDomain: string, limit = 10) {
  return request<ShopifyStoreGovernedActionAuditSummary[]>(
    `/api/shopify/stores/${encodeURIComponent(shopDomain)}/actions/recent?limit=${limit}`,
  )
}

export function reconcileShopifyStoreVectorization(shopDomain: string) {
  return request<ShopifyStoreVectorizationSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/reconcile`, {
    method: 'POST',
  })
}

export function indexAllShopifyStoreVectorization(shopDomain: string) {
  return request<ShopifyStoreVectorizationSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/index-all`, {
    method: 'POST',
  })
}

export function reindexAllShopifyStoreVectorization(shopDomain: string) {
  return request<ShopifyStoreVectorizationSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/reindex-all`, {
    method: 'POST',
  })
}

export function reindexSelectedShopifyStoreVectorization(
  shopDomain: string,
  payload: ShopifyStoreVectorizationSelectedEntitiesRequest,
) {
  return request<ShopifyStoreVectorizationSummary>(
    `/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/reindex-selected`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function updateShopifyStoreVectorizationPolicy(
  shopDomain: string,
  payload: UpdateShopifyStoreVectorizationPolicyRequest,
) {
  return request<ShopifyStoreVectorizationSummary>(`/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/policy`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function fetchShopifyStoreVectorizationEvents(shopDomain: string, limit = 20) {
  return request<ShopifyStoreVectorizationEventSummary[]>(
    `/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/events?limit=${limit}`,
  )
}

export function replayShopifyStoreVectorizationEvent(shopDomain: string, eventId: string) {
  return request<ShopifyStoreVectorizationSummary>(
    `/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/events/${encodeURIComponent(eventId)}/replay`,
    {
      method: 'POST',
    },
  )
}

export function retryLastFailedShopifyStoreVectorizationAutoRun(shopDomain: string) {
  return request<ShopifyStoreVectorizationSummary>(
    `/api/shopify/stores/${encodeURIComponent(shopDomain)}/vectorization/retry-last-failed-auto-run`,
    {
      method: 'POST',
    },
  )
}

export function createMarketplacePublisher(payload: CreateMarketplacePublisherRequest) {
  return request<MarketplacePublisherSummary>('/api/marketplace/publishers', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function updateMarketplacePublisherVerification(
  publisherId: string,
  payload: UpdateMarketplacePublisherVerificationRequest,
) {
  return request<MarketplacePublisherSummary>(`/api/marketplace/publishers/${encodeURIComponent(publisherId)}/verification`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function createMarketplacePublisherSubmission(
  publisherId: string,
  payload: CreateMarketplacePublisherSubmissionRequest,
) {
  return request<MarketplacePublisherSubmissionSummary>(
    `/api/marketplace/publishers/${encodeURIComponent(publisherId)}/submissions`,
    {
      method: 'POST',
      body: stringifyExactJson(payload),
    }, 'default', parseExactJson,
  )
}

export function validateMarketplaceSubmission(
  pluginVersionId: string,
  payload: ReviewMarketplacePublisherSubmissionRequest,
) {
  return request<MarketplacePublisherSubmissionSummary>(
    `/api/marketplace/submissions/${encodeURIComponent(pluginVersionId)}/validate`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function publishMarketplaceSubmission(
  pluginVersionId: string,
  payload: ReviewMarketplacePublisherSubmissionRequest,
) {
  return request<MarketplacePublisherSubmissionSummary>(
    `/api/marketplace/submissions/${encodeURIComponent(pluginVersionId)}/publish`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function rejectMarketplaceSubmission(
  pluginVersionId: string,
  payload: ReviewMarketplacePublisherSubmissionRequest,
) {
  return request<MarketplacePublisherSubmissionSummary>(
    `/api/marketplace/submissions/${encodeURIComponent(pluginVersionId)}/reject`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function bootstrapMarketplaceTemplatePlugin(
  pluginId: string,
  payload: CreateMarketplaceTemplateBootstrapRequest,
) {
  return request<DeploymentSummary>(`/api/marketplace/templates/${encodeURIComponent(pluginId)}/bootstrap`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentMarketplaceInstalls(deploymentId: string) {
  return request<DeploymentMarketplaceInstallSummary[]>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/marketplace-installs`, undefined, 'default', parseExactJson,
  )
}

export function fetchDeploymentMarketplaceImpact(deploymentId: string) {
  return request<DeploymentMarketplaceImpactSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/marketplace-impact`,
  )
}

export function createDeploymentMarketplaceInstall(
  deploymentId: string,
  payload: CreateDeploymentMarketplaceInstallRequest,
) {
  return request<DeploymentMarketplaceInstallSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/marketplace-installs`,
    {
      method: 'POST',
      body: stringifyExactJson(payload),
    }, 'default', parseExactJson,
  )
}

export function updateDeploymentMarketplaceInstall(
  deploymentId: string,
  installId: string,
  payload: UpdateDeploymentMarketplaceInstallRequest,
) {
  return request<DeploymentMarketplaceInstallSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/marketplace-installs/${encodeURIComponent(installId)}`,
    {
      method: 'PUT',
      body: stringifyExactJson(payload),
    }, 'default', parseExactJson,
  )
}

export function deleteDeploymentMarketplaceInstall(deploymentId: string, installId: string, expectedUpdatedAt?: string) {
  return request<void>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/marketplace-installs/${encodeURIComponent(installId)}${expectedUpdatedAt ? `?expectedUpdatedAt=${encodeURIComponent(expectedUpdatedAt)}` : ''}`,
    {
      method: 'DELETE',
    },
  )
}

export function updateDeploymentMarketplaceInstallEntitlement(
  deploymentId: string,
  installId: string,
  payload: UpdateDeploymentMarketplaceEntitlementRequest,
) {
  return request<DeploymentMarketplaceInstallSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/marketplace-installs/${encodeURIComponent(installId)}/entitlement`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function resolveDeploymentMarketplaceInstall(deploymentId: string, installId: string) {
  return request<DeploymentMarketplaceInstallResolutionSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/marketplace-installs/${encodeURIComponent(installId)}/resolve`,
    {
      method: 'POST',
    },
  )
}

export function fetchDocumentStorageBindings(deploymentId: string) {
  return request<DocumentStorageBindingSummary[]>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/document-storage-bindings`,
  )
}

export function upsertDocumentStorageBinding(
  deploymentId: string,
  payload: UpsertDocumentStorageBindingRequest,
  options?: DocumentStorageBindingCommandOptions,
) {
  const params = new URLSearchParams()
  if (options?.bindingSlotId) params.set('bindingSlotId', options.bindingSlotId)
  if (options?.selectedProfileId) params.set('selectedProfileId', options.selectedProfileId)
  const suffix = params.size ? `?${params.toString()}` : ''
  return request<DocumentStorageBindingSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/document-storage-bindings${suffix}`,
    {
      method: 'POST',
      headers: options ? { 'Idempotency-Key': options.operationKey } : undefined,
      body: JSON.stringify(payload),
    },
  )
}

export function deleteDocumentStorageBinding(
  deploymentId: string,
  bindingRef: string,
  options?: Omit<DocumentStorageBindingCommandOptions, 'selectedProfileId'>,
) {
  const params = new URLSearchParams()
  if (options?.bindingSlotId) params.set('bindingSlotId', options.bindingSlotId)
  const suffix = params.size ? `?${params.toString()}` : ''
  return request<void>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/document-storage-bindings/${encodeURIComponent(bindingRef)}${suffix}`,
    { method: 'DELETE', headers: options ? { 'Idempotency-Key': options.operationKey } : undefined },
  )
}

export type DeploymentTargetReference = {
  deploymentId: string
  targetProfileId: string
  releaseId: string
}

export type DeploymentTargetContextSummary = DeploymentTargetReference & {
  publicDocumentAudience?: boolean
  versionId: string
  environmentName: string
  releaseStatus: string
  configHash: string
  runtimeBaseUrl: string
  connectorBaseUrl: string | null
  documentDatasetIds: string[]
  externalIntegrationConfigured: boolean
  conversationHandoverConfigured: boolean
}

export function fetchDeploymentTargetContext(target: DeploymentTargetReference) {
  return request<DeploymentTargetContextSummary>(`${targetReleasePath(target)}/context`)
}

function targetReleasePath(target: DeploymentTargetReference) {
  if (!target.deploymentId || !target.targetProfileId || !target.releaseId) {
    throw new Error('Select a target release before administering this deployment.')
  }
  return `/api/deployments/${encodeURIComponent(target.deploymentId)}/targets/${encodeURIComponent(target.targetProfileId)}/releases/${encodeURIComponent(target.releaseId)}`
}

function documentOperationsPath(target: DeploymentTargetReference) {
  return `${targetReleasePath(target)}/document-knowledge`
}

export function fetchDocumentConnectorStatus(target: DeploymentTargetReference) {
  return request<DocumentConnectorStatus>(
    `${documentOperationsPath(target)}/connector`,
  )
}

export function fetchCustomerHostedUploadStatus(target: DeploymentTargetReference, signal?: AbortSignal) {
  return request<{ enabled: boolean; maxBytes: number; extensions: string[]; message?: string }>(`${documentOperationsPath(target)}/uploads`, { signal })
}

export function uploadCustomerHostedDocument(target: DeploymentTargetReference,
  payload: { datasetId: string; filename: string; contentBase64: string }, operationKey: string, signal: AbortSignal) {
  return request<{ objectReference: string; displayName: string; sizeBytes: number; indexed: boolean }>(
    `${documentOperationsPath(target)}/uploads`, { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: JSON.stringify(payload), signal })
}

export function discoverDocumentSources(
  target: DeploymentTargetReference,
  payload: { datasetId: string; cursor?: string; limit?: number },
) {
  return request<DocumentDiscoveryResult>(
    `${documentOperationsPath(target)}/discover`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchDocumentSources(target: DeploymentTargetReference) {
  return request<DocumentSourceSummary[]>(
    `${documentOperationsPath(target)}/sources`,
  )
}

export function registerDocumentSource(
  target: DeploymentTargetReference,
  payload: { datasetId: string; objectReference: string; visibility?: string; metadata?: Record<string, unknown> },
  operationKey: string,
) {
  return request<DocumentSourceSummary>(
    `${documentOperationsPath(target)}/sources`,
    {
      method: 'POST',
      headers: { 'Idempotency-Key': operationKey },
      body: JSON.stringify(payload),
    },
  )
}

export function fetchDocumentSourceDetail(target: DeploymentTargetReference, sourceId: string) {
  return request<DocumentSourceDetail>(
    `${documentOperationsPath(target)}/sources/${encodeURIComponent(sourceId)}`,
  )
}

export function previewDocumentSource(target: DeploymentTargetReference, sourceId: string) {
  return request<DocumentPreviewResult>(
    `${documentOperationsPath(target)}/sources/${encodeURIComponent(sourceId)}/preview`,
    undefined, 'default', undefined, { timeoutMs: 90_000 },
  )
}

export type DocumentRelevanceJudgment = { sourceId: string; sourceVersion: number; evidenceId: string; grade: number; reviewed: boolean }
export type DocumentPreparationConfig = {
  processing: { chunkTokens: number; overlapTokens: number; minChunkChars: number; minEmbedChars: number; ocrMode: 'AUTO' | 'ALWAYS' | 'OFF'; ocrLanguage: string; ocrDpi: number }
  evaluationOptions: { maxQuestions: number; maxDocuments: number; maxContextCharacters: number; similarityThreshold: number; answerMaxTokens: number }
  questions: { id: string; question: string; referenceAnswer: string; reviewed: boolean; relevanceJudgments?: DocumentRelevanceJudgment[] }[]
}
export type DocumentPreparationSnapshot = {
  sourceId: string; revision: number; sourceVersion: number; activeSourceVersion: number | null
  configuration: DocumentPreparationConfig; ocrLanguages: string[]; ocrAvailable: boolean; reindexRequired: boolean
  evaluationVariants?: DocumentEvaluationVariant[]
  relevanceLabelsSupported?: boolean
  searchConfiguration?: { owner: 'BRAIN'; sharedRetrievalAvailable: boolean; readinessStatus: string
    profile?: { mode: string; maxResults: number; maxContextCharacters: number } | null
    capabilities?: { denseReady: boolean; lexicalReady: boolean; lexicalAlgorithm: string; indexGeneration: string; reason: string } | null }
}
export type DocumentEvaluationVariant = 'CONFIGURED' | 'DENSE_BASELINE' | 'CONFIGURED_WITHOUT_RERANKING'
export type DocumentEvaluationRun = {
  id: string; sourceId: string; status: string; createdAt: string; finishedAt?: string; releaseId: string
  sourceVersion: number; candidateSourceVersion: number; reindexRequired: boolean; providerId: string; rubricVersion: string
  modelCalls: number; maxModelCalls: number; syntheticReferences: boolean; configuration: DocumentPreparationConfig
  cases: { id: string; question: string; referenceAnswer: string; referenceReviewed: boolean; status: string; error?: string; answer?: string
    rankingMetrics?: Record<string, { status: string; score: number | null; explanation: string }>
    retrieval?: DocumentRetrievalProof; evaluatedExcerpts?: { id: string; sourceId: string; content: string }[]
    evaluation?: { providerId: string; rubricVersion: string; metrics: Record<string, { status: string; score: number | null; explanation: string }> }
  }[]
  retrievalVariant?: DocumentEvaluationVariant; comparisonFingerprint?: string; modelBindings?: Record<string, string>
  usage: { kind?: string; model?: string; provider?: string; [key: string]: unknown }[]
}
const preparationPath = (target: DeploymentTargetReference, sourceId: string) => `${documentOperationsPath(target)}/sources/${encodeURIComponent(sourceId)}`
export const fetchDocumentPreparation = (target: DeploymentTargetReference, sourceId: string) => request<DocumentPreparationSnapshot>(`${preparationPath(target, sourceId)}/preparation`)
export const saveDocumentPreparation = (target: DeploymentTargetReference, sourceId: string, expectedRevision: number, configuration: DocumentPreparationConfig) =>
  request<DocumentPreparationSnapshot>(`${preparationPath(target, sourceId)}/preparation`, { method: 'POST', body: JSON.stringify({ expectedRevision, configuration }) })
export const fetchDocumentEvaluations = (target: DeploymentTargetReference, sourceId: string) => request<DocumentEvaluationRun[]>(`${preparationPath(target, sourceId)}/evaluations`)
export const startDocumentEvaluation = (target: DeploymentTargetReference, sourceId: string, expectedRevision: number, operationKey: string, retrievalVariant: DocumentEvaluationVariant = 'CONFIGURED') =>
  request<DocumentEvaluationRun>(`${preparationPath(target, sourceId)}/evaluations`, { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: JSON.stringify({ expectedRevision, ...(retrievalVariant === 'CONFIGURED' ? {} : { retrievalVariant }) }) })
export const cancelDocumentEvaluation = (target: DeploymentTargetReference, sourceId: string, id: string) =>
  request<DocumentEvaluationRun>(`${preparationPath(target, sourceId)}/evaluations/${encodeURIComponent(id)}/cancel`, { method: 'POST', body: '{}' })

function documentCommand(
  target: DeploymentTargetReference,
  sourceId: string,
  operation: 'refresh' | 'index' | 'reconcile',
  operationKey: string,
) {
  return request<DocumentOperationResult>(
    `${documentOperationsPath(target)}/sources/${encodeURIComponent(sourceId)}/${operation}`,
    {
      method: 'POST',
      headers: { 'Idempotency-Key': operationKey },
      body: '{}',
    },
    'default', undefined, { timeoutMs: operation === 'index' ? 90_000 : 30_000 },
  )
}

export function refreshDocumentSource(target: DeploymentTargetReference, sourceId: string, operationKey: string) {
  return documentCommand(target, sourceId, 'refresh', operationKey)
}

export function indexDocumentSource(target: DeploymentTargetReference, sourceId: string, operationKey: string) {
  return documentCommand(target, sourceId, 'index', operationKey)
}

export function reconcileDocumentSource(target: DeploymentTargetReference, sourceId: string, operationKey: string) {
  return documentCommand(target, sourceId, 'reconcile', operationKey)
}

export function removeDocumentIndex(target: DeploymentTargetReference, sourceId: string, operationKey: string) {
  return request<DocumentOperationResult>(
    `${documentOperationsPath(target)}/sources/${encodeURIComponent(sourceId)}`,
    { method: 'DELETE', headers: { 'Idempotency-Key': operationKey } },
  )
}

export function verifyDocumentRetrieval(
  target: DeploymentTargetReference,
  payload: { query: string; limit?: number },
) {
  return request<DocumentRetrievalProof>(
    `${documentOperationsPath(target)}/retrieval-proof`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchDocumentRetentionStatus(target: DeploymentTargetReference) {
  return request<DocumentRetentionStatus>(
    `${documentOperationsPath(target)}/retention`,
  )
}

export function cleanupDocumentRetention(target: DeploymentTargetReference, operationKey: string) {
  return request<DocumentRetentionCleanupResult>(
    `${documentOperationsPath(target)}/retention/cleanup`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: '{}' },
  )
}

export function fetchDeploymentIntegrations(target: DeploymentTargetReference) {
  return request<DeploymentIntegrationOverview>(
    `${targetReleasePath(target)}/integrations`,
  )
}

export function fetchDeploymentIntegrationSource(target: DeploymentTargetReference, sourceId: string) {
  return request<IntegrationSourceSummary>(
    `${targetReleasePath(target)}/integrations/sources/${encodeURIComponent(sourceId)}`,
  )
}

export function reconcileDeploymentIntegrationSource(
  target: DeploymentTargetReference,
  sourceId: string,
  operationKey: string,
) {
  return request<IntegrationSyncState>(
    `${targetReleasePath(target)}/integrations/sources/${encodeURIComponent(sourceId)}/reconcile`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: '{}' },
  )
}

export function fetchDeploymentIntegrationWebhookEvents(target: DeploymentTargetReference, sourceId: string) {
  return request<IntegrationWebhookEvent[]>(
    `${targetReleasePath(target)}/integrations/webhooks/${encodeURIComponent(sourceId)}/events`,
  )
}

export function replayDeploymentIntegrationWebhook(
  target: DeploymentTargetReference,
  sourceId: string,
  eventId: string,
  operationKey: string,
) {
  return request<{ accepted: boolean; duplicate: boolean; status: string; eventId: string; errorClass: string | null }>(
    `${targetReleasePath(target)}/integrations/webhooks/${encodeURIComponent(sourceId)}/events/${encodeURIComponent(eventId)}/replay`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: '{}' },
  )
}

export function fetchConversationHandoverOperations(target: DeploymentTargetReference) {
  return request<ConversationHandoverOperationsOverview>(
    `${targetReleasePath(target)}/integrations/conversation-handover`,
  )
}

export function retryConversationHandoverDispatch(
  target: DeploymentTargetReference,
  dispatchId: string,
  operationKey: string,
) {
  return request<ConversationHandoverOperationsOverview>(
    `${targetReleasePath(target)}/integrations/conversation-handover/dispatches/${encodeURIComponent(dispatchId)}/retry`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: '{}' },
  )
}

export function expireConversationHandover(
  target: DeploymentTargetReference,
  handoverId: string,
  operationKey: string,
) {
  return request<ConversationHandoverOperationsOverview>(
    `${targetReleasePath(target)}/integrations/conversation-handover/handovers/${encodeURIComponent(handoverId)}/expire`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: '{}' },
  )
}

export function fetchDeploymentConfigDiffCenter(deploymentId: string) {
  return request<DeploymentConfigDiffCenterSummary>(`/api/deployments/${deploymentId}/config-diff-center`)
}

export function fetchDeploymentServiceConfigModel(deploymentId: string) {
  return request<DeploymentServiceConfigModelSummary>(`/api/deployments/${deploymentId}/service-config-model`)
}

export function fetchDeploymentServiceNavigation(deploymentId: string) {
  return request<DeploymentServiceNavigationSummary>(`/api/deployments/${deploymentId}/service-navigation`)
}

export function fetchDeploymentRemediation(deploymentId: string) {
  return request<DeploymentRemediationSummary>(`/api/deployments/${deploymentId}/remediation`)
}

export function fetchDeploymentProductionReadiness(deploymentId: string) {
  return request<DeploymentProductionReadinessScorecardSummary>(
    `/api/deployments/${deploymentId}/production-readiness`,
  )
}

export function fetchDeploymentProviderConnectivity(deploymentId: string) {
  return request<DeploymentProviderConnectivitySummary>(
    `/api/deployments/${deploymentId}/provider-connectivity`,
  )
}

export function fetchDeploymentTargetProfiles(providerType?: DeploymentProviderType) {
  const suffix = providerType ? `?providerType=${encodeURIComponent(providerType)}` : ''
  return request<DeploymentTargetProfileSummary[]>(`/api/deployment-provider/target-profiles${suffix}`)
}

export function fetchDeploymentTargetOptions(deploymentId: string) {
  return request<DeploymentTargetProfileSummary[]>(`/api/deployments/${encodeURIComponent(deploymentId)}/target-profiles`)
}

export function createAIWorkspaceConnection(customerId: string, payload: {
  deploymentId: string; targetProfileId: string; releaseId: string | null; displayName: string; operationKey: string
}) {
  return request<PlatformConsumerSummary>(`/api/platform/customers/${encodeURIComponent(customerId)}/ai-workspaces/connections`, {
    method: 'POST', body: JSON.stringify(payload),
  })
}

export type AIWorkspacePreviewCapabilities = {
  runtimeConfigured: boolean | null
  handover: {
    enabled: boolean; userCanCancelPending: boolean; userCanResumeAi: boolean
    intake?: { anonymousAllowed: boolean; fields: Array<{ key: string; label: string;
      type: 'TEXT' | 'EMAIL' | 'PHONE' | 'BOOLEAN' | 'SELECT'; required: boolean; consentRequired: boolean;
      purpose: string; maxLength: number; options: string[] }> }
  }
}

export function fetchAIWorkspacePreviewCapabilities(customerId: string, consumerId: string) {
  return request<AIWorkspacePreviewCapabilities>(`/api/platform/customers/${encodeURIComponent(customerId)}/ai-workspaces/connections/${encodeURIComponent(consumerId)}/preview-capabilities`)
}

export type AIWorkspaceDeploymentUpdateReview = {
  customerId: string; installationId: string; consumerId: string; deploymentId: string; deploymentName: string
  environment: string; draftId: string; fingerprint: string; expectedBindingRevision: number; releaseId: string
  targetProfileId: string; sourceArtifactId: string | null; changedSections: string[]; changedSecurityFields: string[]
  addedOrigins: string[]; removedOrigins: string[]; affectedApps: string[]; unrelatedChanges: boolean
}

export function reviewAIWorkspaceDeploymentUpdate(customerId: string, installationId: string) {
  return request<AIWorkspaceDeploymentUpdateReview>(`/api/platform/customers/${encodeURIComponent(customerId)}/ai-workspace-installations/${encodeURIComponent(installationId)}/deployment-update/review`, { method: 'POST' })
}

export function publishAIWorkspaceDeploymentUpdate(review: AIWorkspaceDeploymentUpdateReview) {
  return request<DeploymentVersionSummary>(`/api/platform/customers/${encodeURIComponent(review.customerId)}/ai-workspace-installations/${encodeURIComponent(review.installationId)}/deployment-update/publish`, {
    method: 'POST', body: JSON.stringify({ draftId: review.draftId, fingerprint: review.fingerprint, expectedBindingRevision: review.expectedBindingRevision }),
  })
}

export function fetchDeploymentSourceArtifacts(serviceName?: string) {
  const suffix = serviceName ? `?serviceName=${encodeURIComponent(serviceName)}` : ''
  return request<DeploymentSourceArtifactSummary[]>(`/api/deployment-provider/source-artifacts${suffix}`)
}

export function fetchCompatibleDeploymentSourceArtifacts(deploymentId: string, versionId: string, signal?: AbortSignal) {
  return request<DeploymentSourceArtifactSummary[]>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/versions/${encodeURIComponent(versionId)}/compatible-source-artifacts`,
    { signal },
  )
}

export function createDeploymentSourceArtifact(payload: CreateDeploymentSourceArtifactRequest) {
  return request<DeploymentSourceArtifactSummary>('/api/deployment-provider/source-artifacts', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function promoteDeploymentSourceArtifact(artifactId: string, promotionChannel = 'staging') {
  return request<DeploymentSourceArtifactSummary>(
    `/api/deployment-provider/source-artifacts/${encodeURIComponent(artifactId)}/promote`,
    {
      method: 'POST',
      body: JSON.stringify({ promotionChannel }),
    },
  )
}

export function patchDeploymentTargetProfile(targetProfileId: string, payload: PatchDeploymentTargetProfileRequest) {
  return request<DeploymentTargetProfileSummary>(
    `/api/deployment-provider/target-profiles/${encodeURIComponent(targetProfileId)}`,
    {
      method: 'PATCH',
      body: JSON.stringify(payload),
    },
  )
}

export function updateDeploymentTargetProfilePlacement(
  targetProfileId: string,
  payload: UpdateDeploymentTargetProfilePlacementRequest,
) {
  return request<DeploymentTargetProfileSummary>(
    `/api/deployment-provider/target-profiles/${encodeURIComponent(targetProfileId)}/placement`,
    {
      method: 'PATCH',
      body: JSON.stringify(payload),
    },
  )
}

export function fetchDeploymentTargetProfilePreflight(targetProfileId: string) {
  return request<DeploymentProviderPreflightSummary>(
    `/api/deployment-provider/target-profiles/${encodeURIComponent(targetProfileId)}/preflight`,
  )
}

export function fetchDeploymentProviderResources(filters?: {
  providerType?: DeploymentProviderType
  deploymentId?: string
  targetProfileId?: string
}) {
  const params = new URLSearchParams()
  if (filters?.providerType) {
    params.set('providerType', filters.providerType)
  }
  if (filters?.deploymentId) {
    params.set('deploymentId', filters.deploymentId)
  }
  if (filters?.targetProfileId) {
    params.set('targetProfileId', filters.targetProfileId)
  }
  const suffix = params.toString() ? `?${params.toString()}` : ''
  return request<DeploymentProviderResourceHandleSummary[]>(`/api/deployment-provider/resources${suffix}`)
}

export function fetchDeploymentProviderResourceStatus(handleId: string) {
  return request<DeploymentProviderResourceStatusSummary>(
    `/api/deployment-provider/resources/${encodeURIComponent(handleId)}/status`,
  )
}

export function fetchDeploymentProviderResourceLogs(handleId: string, lines = 200) {
  return request<DeploymentProviderResourceLogsSummary>(
    `/api/deployment-provider/resources/${encodeURIComponent(handleId)}/logs?lines=${encodeURIComponent(String(lines))}`,
  )
}

export function markDeploymentProviderResourceLifecycleStatus(
  handleId: string,
  payload: { status: string; reason?: string },
) {
  return request<DeploymentProviderResourceLifecycleSummary>(
    `/api/deployment-provider/resources/${encodeURIComponent(handleId)}/lifecycle-status`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function planDeploymentPracticalPromotion(
  deploymentId: string,
  payload: DeploymentPracticalPromotionRequest,
) {
  return request<DeploymentPracticalPromotionSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/practical-promotion/plan`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function requestDeploymentPracticalProductionApply(
  deploymentId: string,
  payload: DeploymentPracticalPromotionRequest,
) {
  return request<DeploymentPracticalPromotionSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/practical-promotion/production-apply`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function activateDeploymentPracticalProductionConsumer(
  deploymentId: string,
  payload: DeploymentPracticalPromotionActivationRequest,
) {
  return request<DeploymentPracticalPromotionSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/practical-promotion/activate-production-consumer`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function rollbackDeploymentPracticalProductionConsumer(
  deploymentId: string,
  payload: DeploymentPracticalPromotionRollbackRequest,
) {
  return request<DeploymentPracticalPromotionSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/practical-promotion/rollback-production-consumer`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function scanDeploymentPracticalPromotionOrphanResources(deploymentId: string, mark = false) {
  return request<DeploymentProviderResourceOrphanScanSummary>(
    `/api/deployments/${encodeURIComponent(deploymentId)}/practical-promotion/orphan-resources?mark=${encodeURIComponent(String(mark))}`,
  )
}

function deploymentProviderResourceAction(
  handleId: string,
  action: 'start' | 'stop' | 'restart',
  reason?: string,
) {
  return request<DeploymentProviderResourceActionSummary>(
    `/api/deployment-provider/resources/${encodeURIComponent(handleId)}/${action}`,
    {
      method: 'POST',
      body: JSON.stringify({ reason }),
    },
  )
}

export function startDeploymentProviderResource(handleId: string, reason?: string) {
  return deploymentProviderResourceAction(handleId, 'start', reason)
}

export function stopDeploymentProviderResource(handleId: string, reason?: string) {
  return deploymentProviderResourceAction(handleId, 'stop', reason)
}

export function restartDeploymentProviderResource(handleId: string, reason?: string) {
  return deploymentProviderResourceAction(handleId, 'restart', reason)
}

export function deleteDeploymentProviderResource(handleId: string, reason?: string) {
  return request<DeploymentProviderResourceActionSummary>(
    `/api/deployment-provider/resources/${encodeURIComponent(handleId)}`,
    {
      method: 'DELETE',
      body: JSON.stringify({ reason }),
    },
  )
}

export function probeDeploymentProviderConnectivity(deploymentId: string, payload: {
  providerConfig: unknown
}) {
  return request<DeploymentProviderConnectivitySummary>(
    `/api/deployments/${deploymentId}/provider-connectivity/probe`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function executeDeploymentRemediation(deploymentId: string, actionKey: string, payload: {
  confirm?: boolean
  reason?: string
  approvalId?: string
}) {
  return request<DeploymentRemediationExecutionSummary>(
    `/api/deployments/${deploymentId}/remediation/${actionKey}`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function fetchDeploymentSecretUsage(deploymentId: string) {
  return request<DeploymentSecretUsageSummary>(`/api/deployments/${deploymentId}/secret-usage`)
}

export function fetchDeploymentSecurityGovernance(deploymentId: string) {
  return request<DeploymentSecurityGovernanceSummary>(`/api/deployments/${deploymentId}/security-governance`)
}

export function fetchDeploymentIntegrationSummary(deploymentId: string) {
  return request<DeploymentIntegrationSummary>(`/api/deployments/${deploymentId}/integration-summary`)
}

export function fetchDeploymentSourceOfTruth(deploymentId: string) {
  return request<DeploymentSourceOfTruthSummary>(`/api/deployments/${deploymentId}/source-of-truth`)
}

export function fetchDeploymentAssignments(deploymentId: string) {
  return request<DeploymentAssignmentSummary[]>(`/api/deployments/${deploymentId}/assignments`)
}

export function fetchDeploymentApprovals(deploymentId: string) {
  return request<DeploymentOperationApprovalSummary[]>(`/api/deployments/${deploymentId}/approvals`)
}

export function createDeploymentApproval(deploymentId: string, payload: {
  operationType: string
  targetVersionId?: string
  reason: string
}) {
  return request<DeploymentOperationApprovalSummary>(`/api/deployments/${deploymentId}/approvals`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function approveDeploymentApproval(approvalId: string, note?: string) {
  return request<DeploymentOperationApprovalSummary>(`/api/deployment-approvals/${approvalId}/approve`, {
    method: 'POST',
    body: JSON.stringify({ note }),
  })
}

export function rejectDeploymentApproval(approvalId: string, note?: string) {
  return request<DeploymentOperationApprovalSummary>(`/api/deployment-approvals/${approvalId}/reject`, {
    method: 'POST',
    body: JSON.stringify({ note }),
  })
}

export function upsertDeploymentAssignment(deploymentId: string, payload: {
  userId: string
  assignmentRole: string
}) {
  return request<DeploymentAssignmentSummary>(`/api/deployments/${deploymentId}/assignments`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function deleteDeploymentAssignment(deploymentId: string, assignmentId: string) {
  return request<void>(`/api/deployments/${deploymentId}/assignments/${assignmentId}`, {
    method: 'DELETE',
  })
}

export function bulkDeploymentAction(payload: {
  action: string
  deploymentIds: string[]
}) {
  return request<BulkDeploymentActionResponse>('/api/deployments/bulk/actions', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function previewDeploymentBundleExport(
  deploymentId: string,
  payload: {
    exportMode: DeploymentBundleExportMode
    includeReleaseEvidence?: boolean
  },
) {
  return request<DeploymentBundleExportPreviewSummary>(`/api/deployments/${deploymentId}/export/preview`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function createDeploymentBundleExport(deploymentId: string, payload: DeploymentBundleExportRequest) {
  return request<DeploymentBundleExportSummary>(`/api/deployments/${deploymentId}/exports`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function previewDeploymentBundleImport(payload: DeploymentBundleImportRequest) {
  return request<DeploymentBundleImportPreviewSummary>('/api/deployment-imports/preview', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function createDeploymentBundleImport(payload: DeploymentBundleImportRequest) {
  return request<DeploymentBundleImportExecutionSummary>('/api/deployment-imports', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentVersions(deploymentId: string, signal?: AbortSignal) {
  return request<DeploymentVersionSummary[]>(`/api/deployments/${deploymentId}/versions`, { signal })
}

export type ExistingVectorBindingSummary = {
  bindingId: string; deploymentId: string; targetProfileId: string; versionId: string
  clusterId: string; deploymentOption: string; endpointHost: string; databaseName: string
  collectionPrefix: string; lifecycle: string; fingerprint: string; checkedAt: string
  authType: 'TOKEN' | 'USERNAME_PASSWORD'
}

export type ExistingVectorBindingRequest = {
  versionId: string; clusterId: string; projectId: string; regionId: string
  expectedDeploymentOption: 'Free' | 'Serverless' | 'Dedicated'; databaseName: string
  authType: 'TOKEN' | 'USERNAME_PASSWORD'; username?: string; password?: string; token?: string
}

function customerExistingVectorPath(deploymentId: string, targetId: string) {
  return `/api/customer-self-service/deployments/${encodeURIComponent(deploymentId)}/targets/${encodeURIComponent(targetId)}/existing-vector-binding`
}

export function fetchCustomerExistingVectorBinding(deploymentId: string, targetId: string) {
  return request<ExistingVectorBindingSummary>(customerExistingVectorPath(deploymentId, targetId))
}

export function bindCustomerExistingVector(deploymentId: string, targetId: string, payload: ExistingVectorBindingRequest) {
  return request<ExistingVectorBindingSummary>(customerExistingVectorPath(deploymentId, targetId), {
    method: 'POST', body: JSON.stringify(payload),
  })
}

export function fetchDeploymentVersionManifest(deploymentId: string, versionId: string) {
  return request<unknown>(`/api/deployments/${encodeURIComponent(deploymentId)}/versions/${encodeURIComponent(versionId)}/artifacts/deployment-manifest.json`)
}

export function fetchRailwayProvisioningPlan(deploymentId: string, versionId: string) {
  return request<RailwayProvisioningPlanSummary>(
    `/api/deployments/${deploymentId}/versions/${versionId}/railway-plan`,
  )
}

export function fetchDeploymentProvisioningPlan(deploymentId: string, versionId: string) {
  return request<DeploymentProvisioningPlanSummary>(
    `/api/deployments/${deploymentId}/versions/${versionId}/provisioning-plan`,
  )
}

export function fetchRailwayPreflight() {
  return request<RailwayPreflightSummary>('/api/platform/provisioning/railway/preflight')
}

export function fetchPlatformDiagnostics() {
  return request<PlatformDiagnosticsSummary>('/api/platform/diagnostics')
}

export function fetchPlatformCoreServices() {
  return request<PlatformCoreServiceSummary[]>('/api/platform/core-services')
}

export function deployPlatformCoreService(serviceRef: string) {
  return request<PlatformCoreServiceActionSummary>(
    `/api/platform/core-services/${encodeURIComponent(serviceRef)}/deploy`,
    {
      method: 'POST',
    },
  )
}

export function restartPlatformCoreService(serviceRef: string) {
  return request<PlatformCoreServiceActionSummary>(
    `/api/platform/core-services/${encodeURIComponent(serviceRef)}/restart`,
    {
      method: 'POST',
    },
  )
}

export function fetchPlatformDiagnosticsLogs(options?: {
  source?: string
  limit?: number
  filter?: string
  startDate?: string
  endDate?: string
}) {
  const params = new URLSearchParams()
  if (options?.source) {
    params.set('source', options.source)
  }
  if (typeof options?.limit === 'number') {
    params.set('limit', String(options.limit))
  }
  if (options?.filter) {
    params.set('filter', options.filter)
  }
  if (options?.startDate) {
    params.set('startDate', options.startDate)
  }
  if (options?.endDate) {
    params.set('endDate', options.endDate)
  }
  const suffix = params.size > 0 ? `?${params.toString()}` : ''
  return request<PlatformRailwayLogsResponse>(`/api/platform/diagnostics/logs${suffix}`)
}

export function fetchRailwayWorkspaceCleanup() {
  return request<RailwayWorkspaceCleanupSummary>('/api/platform/provisioning/railway/workspace-cleanup')
}

export function executeRailwayWorkspaceCleanup(payload: {
  confirm: boolean
  reason: string
  projectIds?: string[]
  serviceIds?: string[]
}) {
  return request<RailwayWorkspaceCleanupExecutionSummary>('/api/platform/provisioning/railway/workspace-cleanup', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchPlatformSecrets() {
  return request<PlatformSecretSummary[]>('/api/platform/secrets')
}

export function fetchPlatformDeploymentOverrideSecrets() {
  return request<PlatformDeploymentOverrideSecretSummary[]>('/api/platform/secrets/deployment-overrides')
}

export function fetchPlatformSecretAuditEvents() {
  return request<PlatformAuditEventSummary[]>('/api/platform/secrets/audit-events')
}

export function fetchPlatformUsers() {
  return request<PlatformUserSummary[]>('/api/platform/users')
}

export function fetchPlatformCustomers() {
  return request<PlatformCustomerSummary[]>('/api/platform/customers')
}

export function fetchAIWorkspaceCatalog() {
  return request<AIWorkspaceCatalogSummary>('/api/platform/ai-workspaces/catalog')
}

export function fetchAIWorkspaceInstallations(customerId: string) {
  return request<AIWorkspaceInstallationSummary[]>(
    `/api/platform/customers/${customerId}/ai-workspace-installations`,
  )
}

export function createAIWorkspaceInstallation(
  customerId: string,
  payload: SaveAIWorkspaceInstallationRequest,
  operationKey: string,
) {
  return request<AIWorkspaceInstallationSummary>(
    `/api/platform/customers/${customerId}/ai-workspace-installations`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey }, body: JSON.stringify(payload) },
  )
}

export function updateAIWorkspaceInstallation(
  customerId: string,
  installationId: string,
  payload: SaveAIWorkspaceInstallationRequest,
  operationKey: string,
) {
  return request<AIWorkspaceInstallationSummary>(
    `/api/platform/customers/${customerId}/ai-workspace-installations/${encodeURIComponent(installationId)}`,
    { method: 'PUT', headers: { 'Idempotency-Key': operationKey }, body: JSON.stringify(payload) },
  )
}

export function activateAIWorkspaceInstallation(customerId: string, installationId: string, operationKey: string) {
  return request<AIWorkspaceInstallationSummary>(
    `/api/platform/customers/${customerId}/ai-workspace-installations/${encodeURIComponent(installationId)}/activate`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey } },
  )
}

export function disableAIWorkspaceInstallation(customerId: string, installationId: string, operationKey: string) {
  return request<AIWorkspaceInstallationSummary>(
    `/api/platform/customers/${customerId}/ai-workspace-installations/${encodeURIComponent(installationId)}/disable`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey } },
  )
}

export function deleteAIWorkspaceInstallation(customerId: string, installationId: string, operationKey: string) {
  return request<void>(
    `/api/platform/customers/${customerId}/ai-workspace-installations/${encodeURIComponent(installationId)}`,
    { method: 'DELETE', headers: { 'Idempotency-Key': operationKey } },
  )
}

export function fetchAIWorkspaceReadiness(customerId: string, installationId: string) {
  return request<AIWorkspaceReadinessSummary>(
    `/api/platform/customers/${customerId}/ai-workspace-installations/${encodeURIComponent(installationId)}/readiness`,
  )
}

export function verifyAIWorkspaceDomain(
  customerId: string,
  installationId: string,
  hostname: string,
  operationKey: string,
) {
  return request<AIWorkspaceInstallationSummary['domains'][number]>(
    `/api/platform/customers/${customerId}/ai-workspace-installations/${encodeURIComponent(installationId)}/domains/${encodeURIComponent(hostname)}/verify`,
    { method: 'POST', headers: { 'Idempotency-Key': operationKey } },
  )
}

export function fetchThinkerSessions(params?: { shopDomain?: string; deploymentId?: string; status?: string }) {
  const search = new URLSearchParams()
  if (params?.shopDomain) search.set('shopDomain', params.shopDomain)
  if (params?.deploymentId) search.set('deploymentId', params.deploymentId)
  if (params?.status) search.set('status', params.status)
  const suffix = search.size > 0 ? `?${search.toString()}` : ''
  return request<ThinkerIssueSessionSummary[]>(`/api/operator/thinker/sessions${suffix}`)
}

export function fetchThinkerSession(sessionId: string) {
  return request<ThinkerIssueSessionDetail>(`/api/operator/thinker/sessions/${encodeURIComponent(sessionId)}`)
}

export function fetchThinkerEvidence(sessionId: string) {
  return request<ThinkerEvidenceItemSummary[]>(`/api/operator/thinker/sessions/${encodeURIComponent(sessionId)}/evidence`)
}

export async function downloadThinkerSessionExport(sessionId: string) {
  const apiKey = getStoredPlatformApiKey()
  const response = await fetch(`${apiBaseUrl}/api/operator/thinker/sessions/${encodeURIComponent(sessionId)}/export`, {
    credentials: 'include',
    headers: {
      ...(apiKey ? { 'X-PLATFORM-API-KEY': apiKey } : {}),
    },
  })
  if (!response.ok) {
    const message = await response.text()
    throw new PlatformApiError(response.status, message || `Request failed with status ${response.status}`)
  }
  return response.blob()
}

export function createThinkerSession(payload: {
  deploymentId: string
  shopDomain?: string
  userQuestion: string
  userSafeAnswer?: string
  semanticDecision: ThinkerSemanticDecisionInput
  evidence?: Array<{
    kind?: string
    sourceKind?: string
    sourceIdentifier?: string
    freshness?: string
    confidence?: number
    summary: string
    safeSummary?: string
  }>
}) {
  return request<ThinkerIssueSessionSummary>('/api/operator/thinker/sessions', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchThinkerDeploymentControl(deploymentId: string) {
  return request<ThinkerDeploymentControlSummary>(`/api/operator/thinker/deployments/${encodeURIComponent(deploymentId)}/control`)
}

export function updateThinkerDeploymentControl(deploymentId: string, payload: {
  thinkerEnabled?: boolean
  resolverPreviewEnabled?: boolean
  governedExecutionEnabled?: boolean
  disabledActionFamilies?: string[]
}) {
  return request<ThinkerDeploymentControlSummary>(`/api/operator/thinker/deployments/${encodeURIComponent(deploymentId)}/control`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function fetchThinkerReadiness() {
  return request<ThinkerReadinessSummary>('/api/operator/thinker/readiness')
}

export function createResolverProposal(payload: {
  sessionId: string
  actionId?: string
  actionFamily?: string
  targetDomain?: string
  productBoundary?: string
  parameters?: Record<string, unknown>
  sourceEvidenceItemIds?: string[]
  proposalText: string
}) {
  return request<ResolverIntentProposalSummary>('/api/operator/resolver/proposals', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchResolverProposals() {
  return request<ResolverIntentProposalSummary[]>('/api/operator/resolver/proposals')
}

export function fetchResolverPolicyDecisions() {
  return request<ResolverPolicyDecisionSummary[]>('/api/operator/resolver/policy-decisions')
}

export function runResolverDryRun(proposalId: string) {
  return request<ResolverDryRunSummary>(`/api/operator/resolver/proposals/${encodeURIComponent(proposalId)}/dry-run`, {
    method: 'POST',
  })
}

export function executeResolverProposal(proposalId: string, payload: { idempotencyKey: string; confirmationText: string; dryRunId?: string }) {
  return request<ResolverExecutionSummary>(`/api/operator/resolver/proposals/${encodeURIComponent(proposalId)}/execute`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchResolverExecutions() {
  return request<ResolverExecutionSummary[]>('/api/operator/resolver/executions')
}

export function createPlatformCustomer(payload: {
  name: string
  description?: string
}) {
  return request<PlatformCustomerSummary>('/api/platform/customers', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function updatePlatformCustomer(customerId: string, payload: {
  name: string
  description?: string
}) {
  return request<PlatformCustomerSummary>(`/api/platform/customers/${customerId}`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function createPlatformTenant(customerId: string, payload: {
  name: string
  description?: string
}) {
  return request<PlatformTenantSummary>(`/api/platform/customers/${customerId}/tenants`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function updatePlatformTenant(tenantId: string, payload: {
  name: string
  description?: string
}) {
  return request<PlatformTenantSummary>(`/api/platform/customers/tenants/${tenantId}`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function fetchPlatformConsumers(customerId: string) {
  return request<PlatformConsumerSummary[]>(`/api/platform/customers/${customerId}/consumers`)
}

export function createPlatformConsumer(customerId: string, payload: {
  consumerId: string
  displayName: string
  description?: string
  deploymentId?: string
  bindingReason?: string
}) {
  return request<PlatformConsumerSummary>(`/api/platform/customers/${customerId}/consumers`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function updatePlatformConsumer(customerId: string, consumerId: string, payload: {
  displayName: string
  description?: string
  status: string
}) {
  return request<PlatformConsumerSummary>(`/api/platform/customers/${customerId}/consumers/${encodeURIComponent(consumerId)}`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function updatePlatformConsumerBinding(customerId: string, consumerId: string, payload: {
  deploymentId?: string
  releaseId?: string
  targetProfileId?: string
  reason?: string
  expectedBindingRevision: number
  operationKey: string
}) {
  return request<PlatformConsumerSummary>(
    `/api/platform/customers/${customerId}/consumers/${encodeURIComponent(consumerId)}/binding`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function deletePlatformConsumer(customerId: string, consumerId: string) {
  return request<void>(`/api/platform/customers/${customerId}/consumers/${encodeURIComponent(consumerId)}`, {
    method: 'DELETE',
  })
}

export function fetchPlatformConsumerBindingHistory(customerId: string, consumerId: string) {
  return request<PlatformConsumerBindingHistorySummary[]>(
    `/api/platform/customers/${customerId}/consumers/${encodeURIComponent(consumerId)}/history`,
  )
}

export function fetchPlatformTenantSharedVectorHandles(tenantId: string) {
  return request<PlatformTenantSharedVectorHandleSummary[]>(
    `/api/platform/customers/tenants/${tenantId}/shared-vector-handles`,
  )
}

export function purgePlatformTenantSharedVectorHandles(
  tenantId: string,
  payload: PurgePlatformTenantSharedVectorHandlesRequest,
) {
  return request<PurgePlatformTenantSharedVectorHandlesSummary>(
    `/api/platform/customers/tenants/${tenantId}/shared-vector-handles/purge`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function fetchPlatformUserAccessOverview(deploymentId?: string) {
  const params = new URLSearchParams()
  if (deploymentId) {
    params.set('deploymentId', deploymentId)
  }
  const suffix = params.toString().length > 0 ? `?${params.toString()}` : ''
  return request<PlatformUserAccessSummary[]>(`/api/platform/users/access-overview${suffix}`)
}

export function createPlatformUser(payload: {
  email: string
  displayName: string
  password: string
  role: string
  customerId?: string
}) {
  return request<PlatformUserSummary>('/api/platform/users', {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function updatePlatformUser(userId: string, payload: {
  displayName: string
  role: string
  status: string
  customerId?: string
}) {
  return request<PlatformUserSummary>(`/api/platform/users/${userId}`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function resetPlatformUserPassword(userId: string, payload: { password: string }) {
  return request<PlatformUserSummary>(`/api/platform/users/${userId}/reset-password`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentReleases(deploymentId: string) {
  return request<DeploymentReleaseSummary[]>(`/api/deployments/${deploymentId}/releases`)
}

export function brainRebuildApi(deploymentId: string, releaseId: string) {
  const path = `/api/deployments/${encodeURIComponent(deploymentId)}/rebuild/${encodeURIComponent(releaseId)}`
  return {
    available: () => request<boolean>(path + '/available'),
    preview: () => request<import('../brain/BrainRebuildAction').RebuildPlan>(path + '/preview'),
    start: ({ operationId, expires, reviewId }: import('../brain/BrainRebuildAction').RebuildPlan) =>
      request<import('../brain/BrainRebuildAction').RebuildJob>(path, {
        method: 'POST', body: JSON.stringify({ operationId, expires, reviewId }),
      }),
    status: ({ operationId }: { operationId: string }) =>
      request<import('../brain/BrainRebuildAction').RebuildJob>(path + '/advance', {
        method: 'POST', headers: { 'Idempotency-Key': operationId },
      }),
  }
}

export function reconcileDeploymentRelease(deploymentId: string) {
  return request<DeploymentReleaseSummary>(`/api/deployments/${deploymentId}/releases/reconcile`, {
    method: 'POST',
  })
}

export function fetchDeploymentVerificationRuns(deploymentId: string) {
  return request<DeploymentVerificationRunSummary[]>(`/api/deployments/${deploymentId}/verification-runs`)
}

export function fetchDeploymentHostedVerificationRuns(deploymentId: string) {
  return request<DeploymentHostedVerificationRunSummary[]>(
    `/api/deployments/${deploymentId}/hosted-verifications`,
  )
}

export function fetchDeploymentRailwayLogs(
  deploymentId: string,
  options?: {
    releaseId?: string
    service?: string
    source?: string
    limit?: number
    filter?: string
    startDate?: string
    endDate?: string
  },
) {
  const params = new URLSearchParams()
  if (options?.releaseId) {
    params.set('releaseId', options.releaseId)
  }
  if (options?.service) {
    params.set('service', options.service)
  }
  if (options?.source) {
    params.set('source', options.source)
  }
  if (typeof options?.limit === 'number') {
    params.set('limit', String(options.limit))
  }
  if (options?.filter) {
    params.set('filter', options.filter)
  }
  if (options?.startDate) {
    params.set('startDate', options.startDate)
  }
  if (options?.endDate) {
    params.set('endDate', options.endDate)
  }
  const suffix = params.size > 0 ? `?${params.toString()}` : ''
  return request<DeploymentRailwayLogsResponse>(`/api/deployments/${deploymentId}/railway-logs${suffix}`)
}

export function rerunDeploymentVerification(deploymentId: string, releaseId?: string) {
  const suffix = releaseId ? `?${new URLSearchParams({ releaseId })}` : ''
  return request<DeploymentVerificationRunSummary>(
    `/api/deployments/${deploymentId}/verification-runs/recheck${suffix}`,
    {
      method: 'POST',
    },
  )
}

export function dispatchDeploymentHostedVerification(
  deploymentId: string,
  payload: {
    profile: string
    verifyWrite?: boolean
  },
) {
  return request<DeploymentHostedVerificationDispatchSummary>(
    `/api/deployments/${deploymentId}/hosted-verifications`,
    {
      method: 'POST',
      body: JSON.stringify(payload),
    },
  )
}

export function fetchDeploymentVerificationRollouts() {
  return request<DeploymentVerificationRolloutSummary>('/api/deployments/verification-rollouts')
}

export function recreateDeploymentVerificationRollouts(rolloutKeys?: string[]) {
  return request<DeploymentVerificationRolloutSummary>('/api/deployments/verification-rollouts/recreate', {
    method: 'POST',
    ...(rolloutKeys && rolloutKeys.length > 0
      ? { body: JSON.stringify({ rolloutKeys }) }
      : {}),
  })
}

export function fetchPlatformVerificationSuiteDefinitions() {
  return request<PlatformVerificationSuiteDefinitionSummary[]>('/api/verification-suites')
}

export function fetchPlatformVerificationSuiteRuns() {
  return request<PlatformVerificationSuiteRunSummary[]>('/api/verification-suites/runs')
}

export function fetchPlatformVerificationSuiteRun(runId: string) {
  return request<PlatformVerificationSuiteRunSummary>(`/api/verification-suites/runs/${runId}`)
}

export function fetchPlatformVerificationReleaseGate() {
  return request<PlatformVerificationReleaseGateSummary>('/api/verification-suites/release-gate')
}

export function fetchShopifyReadinessAuditState() {
  return request<ShopifyReadinessAuditStateSummary>('/api/shopify/readiness-audit/latest')
}

export function dispatchPlatformVerificationSuiteRun(
  suiteKey: string,
  payload?: {
    allowControlPlaneRepair?: boolean
    deploymentBehaviorExpectations?: {
      behaviorType: 'CONVERSATIONAL' | 'AGENTIC_SPECIALIST_TEAM' | 'SMART_BRAIN'
      templatePluginId: string
      templatePluginVersion: string
      targetProfileId: string
      sourceArtifactId: string
      environment: 'staging' | 'production'
      keepDeployment: boolean
    }
    documentKnowledgeExpectations?: {
      deploymentId: string
      targetProfileId: string
      releaseId: string
      datasetId: string
      textObjectReference: string
      textRetrievalQuery: string
      jsonObjectReference: string
      jsonRetrievalQuery: string
      expectedConnectorType: 'S3_COMPATIBLE_OBJECT_STORAGE' | 'MOUNTED_FOLDER' | ''
      cleanupIndex: boolean
    }
  },
) {
  return request<PlatformVerificationSuiteDispatchSummary>(`/api/verification-suites/${suiteKey}/runs`, {
    method: 'POST',
    body: JSON.stringify({
      allowControlPlaneRepair: payload?.allowControlPlaneRepair ?? false,
      deploymentBehaviorExpectations: payload?.deploymentBehaviorExpectations,
      documentKnowledgeExpectations: payload?.documentKnowledgeExpectations,
    }),
  })
}

export function cleanupDeploymentVerificationRollouts(rolloutKeys?: string[]) {
  return request<DeploymentVerificationRolloutSummary>('/api/deployments/verification-rollouts/cleanup', {
    method: 'POST',
    ...(rolloutKeys && rolloutKeys.length > 0
      ? { body: JSON.stringify({ rolloutKeys }) }
      : {}),
  })
}

export function hardResetDeploymentVerificationRollouts(rolloutKeys?: string[]) {
  return request<DeploymentVerificationRolloutSummary>('/api/deployments/verification-rollouts/hard-reset', {
    method: 'POST',
    ...(rolloutKeys && rolloutKeys.length > 0
      ? { body: JSON.stringify({ rolloutKeys }) }
      : {}),
  })
}

export function rolloutEcommerceDemoDeployment() {
  return request<DeploymentOverviewSummary>('/api/deployments/ecommerce-demo/rollout', {
    method: 'POST',
  })
}

export function publishDeploymentDraft(draftId: string) {
  return request<DeploymentVersionSummary>(`/api/deployment-drafts/${draftId}/publish`, {
    method: 'POST',
  })
}

export function validateDeploymentDraft(draftId: string) {
  return request<DraftValidationResponse>(`/api/deployment-drafts/${draftId}/validate`, {
    method: 'POST',
  })
}

export function updateDeploymentDraft(draftId: string, payload: UpdateDeploymentDraftRequest) {
  return request<DeploymentDraftResponse>(`/api/deployment-drafts/${draftId}`, {
    method: 'PUT',
    body: stringifyExactJson(payload),
  }, 'default', parseExactJson)
}

export function resetDeploymentToTemplate(deploymentId: string) {
  return request<DeploymentDraftResponse>(`/api/deployments/${encodeURIComponent(deploymentId)}/template-reset`, {
    method: 'POST',
  })
}

export function previewDeploymentEntityConfigMigration(draftId: string) {
  return request<DeploymentEntityConfigMigrationSummary>(
    `/api/deployment-drafts/${draftId}/entity-config-migration/preview`,
    { method: 'POST' },
  )
}

export function applyDeploymentEntityConfigMigration(draftId: string) {
  return request<DeploymentEntityConfigMigrationSummary>(
    `/api/deployment-drafts/${draftId}/entity-config-migration/apply`,
    { method: 'POST' },
  )
}

export function applyDeploymentCuratedModule(
  deploymentId: string,
  payload: UpdateDeploymentCuratedModuleRequest,
) {
  return request<DeploymentDraftResponse>(`/api/deployments/${deploymentId}/curated-module`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentPromptRevisions(deploymentId: string) {
  return request<DeploymentPromptRevisionSummary[]>(`/api/deployments/${deploymentId}/prompt-revisions`)
}

export function fetchDeploymentPromptBaseline(deploymentId: string) {
  return request<DeploymentPromptBaselineSummary>(`/api/deployments/${deploymentId}/prompt-baseline`)
}

export function createDeploymentPromptRevision(
  deploymentId: string,
  payload: CreateDeploymentPromptRevisionRequest,
) {
  return request<DeploymentPromptRevisionSummary>(`/api/deployments/${deploymentId}/prompt-revisions`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function restoreDeploymentPromptRevision(deploymentId: string, revisionId: string) {
  return request<DeploymentDraftResponse>(
    `/api/deployments/${deploymentId}/prompt-revisions/${revisionId}/restore`,
    {
      method: 'POST',
    },
  )
}

export function queryDeploymentPocChat(deploymentId: string, payload: DeploymentPocChatQueryRequest) {
  return request<DeploymentPocChatQueryResponse>(`/api/deployments/${deploymentId}/poc-chat/query`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentPocWorkspace(deploymentId: string) {
  return request<DeploymentPocWorkspaceSummary>(`/api/deployments/${deploymentId}/poc`)
}

export function fetchDeploymentPocPromptSession(deploymentId: string) {
  return request<DeploymentPocPromptSessionSummary>(`/api/deployments/${deploymentId}/poc/prompt-session`)
}

export function updateDeploymentPocPromptSession(
  deploymentId: string,
  payload: UpdateDeploymentPocPromptSessionRequest,
) {
  return request<DeploymentPocPromptSessionSummary>(`/api/deployments/${deploymentId}/poc/prompt-session`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function clearDeploymentPocPromptSession(deploymentId: string) {
  return request<void>(`/api/deployments/${deploymentId}/poc/prompt-session`, {
    method: 'DELETE',
  })
}

export function runDeploymentPocImport(deploymentId: string, payload: DeploymentPocImportRequest) {
  return request<DeploymentPocImportRunSummary>(`/api/deployments/${deploymentId}/poc/import-runs`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentPocChatSuggestions(
  deploymentId: string,
  payload: DeploymentPocChatSuggestionsRequest,
) {
  return request<DeploymentPocChatSuggestionsResponse>(`/api/deployments/${deploymentId}/poc-chat/suggestions`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentPocRuntimeAuthContext(deploymentId: string, authPath?: DeploymentPocAuthPath) {
  const suffix = authPath ? `?authPath=${encodeURIComponent(authPath)}` : ''
  return request<DeploymentPocRuntimeAuthContextSummary>(
    `/api/deployments/${deploymentId}/poc-chat/auth-context${suffix}`,
  )
}

export function fetchDeploymentPocConversation(
  deploymentId: string,
  conversationId: string,
  authPath?: DeploymentPocAuthPath,
) {
  const suffix = authPath ? `?authPath=${encodeURIComponent(authPath)}` : ''
  return request<DeploymentPocConversationResponse>(
    `/api/deployments/${deploymentId}/poc-chat/conversations/${encodeURIComponent(conversationId)}${suffix}`,
  )
}

export function deleteDeploymentPocConversation(
  deploymentId: string,
  conversationId: string,
  authPath?: DeploymentPocAuthPath,
) {
  const suffix = authPath ? `?authPath=${encodeURIComponent(authPath)}` : ''
  return request<void>(
    `/api/deployments/${deploymentId}/poc-chat/conversations/${encodeURIComponent(conversationId)}${suffix}`,
    {
      method: 'DELETE',
    },
  )
}

export function clearDeploymentPocRuntimeVectors(
  deploymentId: string,
  payload: DeploymentPocRuntimeResetRequest,
) {
  return request<DeploymentPocRuntimeResetResponse>(`/api/deployments/${deploymentId}/poc/reset/runtime-vectors`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchDeploymentPocScenarios(deploymentId: string) {
  return request<DeploymentPocScenarioSummary[]>(`/api/deployments/${deploymentId}/poc/scenarios`)
}

export function createDeploymentPocScenario(
  deploymentId: string,
  payload: UpsertDeploymentPocScenarioRequest,
) {
  return request<DeploymentPocScenarioSummary>(`/api/deployments/${deploymentId}/poc/scenarios`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function updateDeploymentPocScenario(
  deploymentId: string,
  scenarioId: string,
  payload: UpsertDeploymentPocScenarioRequest,
) {
  return request<DeploymentPocScenarioSummary>(
    `/api/deployments/${deploymentId}/poc/scenarios/${encodeURIComponent(scenarioId)}`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function deleteDeploymentPocScenario(deploymentId: string, scenarioId: string) {
  return request<void>(`/api/deployments/${deploymentId}/poc/scenarios/${encodeURIComponent(scenarioId)}`, {
    method: 'DELETE',
  })
}

export function updatePlatformSecret(name: string, value: string) {
  return request<PlatformSecretSummary>(`/api/platform/secrets/${name}`, {
    method: 'PUT',
    body: JSON.stringify({ value }),
  })
}

export function upsertPlatformDeploymentOverrideSecret(
  name: string,
  payload: {
    secretPurpose: string
    value: string
    deploymentId?: string
    cleanupPolicy?: string
  },
) {
  return request<PlatformDeploymentOverrideSecretSummary>(`/api/platform/secrets/deployment-overrides/${name}`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function clearPlatformSecret(name: string) {
  return request<PlatformSecretSummary>(`/api/platform/secrets/${name}`, {
    method: 'DELETE',
  })
}

export function clearPlatformDeploymentOverrideSecret(name: string) {
  return request<PlatformDeploymentOverrideSecretSummary>(`/api/platform/secrets/deployment-overrides/${name}`, {
    method: 'DELETE',
  })
}

export function fetchDeploymentProviderSecretBindings(deploymentId: string) {
  return request<DeploymentProviderSecretBindingCatalogSummary>(
    `/api/deployments/${deploymentId}/provider-secret-bindings`,
  )
}

export function fetchCustomerDeploymentSecrets(deploymentId: string) {
  return request<CustomerDeploymentSecretCatalogue>(`/api/deployments/${encodeURIComponent(deploymentId)}/secrets`)
}

export function createCustomerDeploymentSecret(deploymentId: string, payload: { name: string; purpose: string; value: string; secondaryValue?: string }) {
  return request<CustomerDeploymentSecret[]>(`/api/deployments/${encodeURIComponent(deploymentId)}/secrets`, { method: 'POST', body: JSON.stringify(payload) })
}

export function rotateCustomerDeploymentSecret(deploymentId: string, name: string, value: string) {
  return request<CustomerDeploymentSecret>(`/api/deployments/${encodeURIComponent(deploymentId)}/secrets/${encodeURIComponent(name)}`, { method: 'PUT', body: JSON.stringify({ value }) })
}

export function deleteCustomerDeploymentSecret(deploymentId: string, name: string) {
  return request<void>(`/api/deployments/${encodeURIComponent(deploymentId)}/secrets/${encodeURIComponent(name)}`, { method: 'DELETE' })
}

export function upsertDeploymentProviderSecretBinding(
  deploymentId: string,
  payload: {
    secretPurpose: string
    bindingMode: string
    secretName?: string
    secondarySecretName?: string
  },
) {
  return request<DeploymentProviderSecretBindingSummary>(
    `/api/deployments/${deploymentId}/provider-secret-bindings`,
    {
      method: 'PUT',
      body: JSON.stringify(payload),
    },
  )
}

export function clearDeploymentProviderSecretBinding(deploymentId: string, secretPurpose: string) {
  return request<void>(`/api/deployments/${deploymentId}/provider-secret-bindings/${encodeURIComponent(secretPurpose)}`, {
    method: 'DELETE',
  })
}

export function applyDeploymentVersion(
  deploymentId: string,
  versionId: string,
  targetProfileId?: string,
  sourceArtifactId?: string,
  operationKey?: string,
) {
  const params = new URLSearchParams()
  if (targetProfileId) {
    params.set('targetProfileId', targetProfileId)
  }
  if (sourceArtifactId) {
    params.set('sourceArtifactId', sourceArtifactId)
  }
  const suffix = params.toString() ? `?${params.toString()}` : ''
  return request<DeploymentReleaseSummary>(`/api/deployments/${deploymentId}/apply/${versionId}${suffix}`, {
    method: 'POST',
    headers: operationKey ? { 'Idempotency-Key': operationKey } : undefined,
  })
}

export function applyDeploymentVersionWithApproval(
  deploymentId: string,
  versionId: string,
  approvalId?: string,
  targetProfileId?: string,
  sourceArtifactId?: string,
  operationKey?: string,
) {
  const params = new URLSearchParams()
  if (approvalId) {
    params.set('approvalId', approvalId)
  }
  if (targetProfileId) {
    params.set('targetProfileId', targetProfileId)
  }
  if (sourceArtifactId) {
    params.set('sourceArtifactId', sourceArtifactId)
  }
  const suffix = params.toString() ? `?${params.toString()}` : ''
  return request<DeploymentReleaseSummary>(`/api/deployments/${deploymentId}/apply/${versionId}${suffix}`, {
    method: 'POST',
    headers: operationKey ? { 'Idempotency-Key': operationKey } : undefined,
  })
}

export type VectorizationSourceConnectionSummary = {
  id: string
  deploymentId: string
  name: string
  adapterType: string
  authMode: string
  status: string
  connectionConfig: unknown
  secretReferences: unknown
  discoverySummary: unknown
  createdAt: string
  updatedAt: string
}

export type VectorizationPlanRevisionSummary = {
  id: string
  revisionNumber: number
  status: string
  sourceConnectionId: string | null
  entityScope: unknown
  mappingConfig: unknown
  executionConfig: unknown
  indexedOutputHash: string | null
  createdAt: string
  updatedAt: string
}

export type VectorizationPlanSummary = {
  id: string
  deploymentId: string
  name: string
  status: string
  runnerMode: string
  syncState: string
  syncReasonCodes: string[]
  syncReasonDetails: unknown
  activeIndexedOutputHash: string | null
  lastSuccessfulIndexedOutputHash: string | null
  activeRevisionId: string | null
  sourceConnectionId: string | null
  lastRunId: string | null
  lastSuccessfulRunId: string | null
  manuallyConfirmedAt: string | null
  deferredReindexAt: string | null
  activeRevision: VectorizationPlanRevisionSummary | null
  createdAt: string
  updatedAt: string
}

export type VectorizationRunSummary = {
  id: string
  reason: string
  requestedStatus: string
  status: string
  runnerMode: string
  entityScope: string[]
  progressSummary: unknown
  checkpointSummary: unknown
  errorSummary: unknown
  claimedByRegistrationId: string | null
  claimedBySessionId: string | null
  runnerInstanceId: string | null
  productVersion: string | null
  compatibilityVersion: string | null
  leaseExpiresAt: string | null
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  updatedAt: string
}

export type VectorizationCheckpointSummary = {
  id: string
  entityType: string | null
  checkpointType: string
  checkpointValue: string | null
  progress: unknown
  details: unknown
  createdAt: string
  updatedAt: string
}

export type VectorizationFailureBucketSummary = {
  id: string
  entityType: string | null
  errorCode: string
  summary: string
  sample: unknown
  occurrences: number
  createdAt: string
  updatedAt: string
}

export type VectorizationRunDetailsSummary = {
  deploymentId: string
  run: VectorizationRunSummary
  checkpoints: VectorizationCheckpointSummary[]
  failureBuckets: VectorizationFailureBucketSummary[]
}

export type VectorizationVerificationRunSummary = {
  id: string
  verificationType: string
  executionMode: string
  status: string
  entityScope: string[]
  summary: unknown
  linkedVectorizationRunId: string | null
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  updatedAt: string
}

export type VectorizationVerificationStepSummary = {
  id: string
  stepKey: string
  stepName: string
  status: string
  details: unknown
  createdAt: string
  updatedAt: string
}

export type VectorizationVerificationRunDetailsSummary = {
  deploymentId: string
  verificationRun: VectorizationVerificationRunSummary
  steps: VectorizationVerificationStepSummary[]
  linkedVectorizationRun: VectorizationRunSummary | null
}

export type VectorizationRunnerSummary = {
  registrationId: string
  runnerMode: string
  registrationStatus: string
  compatibilityStatus: string
  tokenHint: string | null
  tokenExpiresAt: string | null
  runnerInstanceId: string | null
  productVersion: string | null
  compatibilityVersion: string | null
  lastConnectedAt: string | null
  lastSessionHeartbeatAt: string | null
  lastSessionExpiresAt: string | null
}

export type VectorizationOverviewSummary = {
  deploymentId: string
  customerId: string
  tenantId: string
  activeVersionId: string | null
  activeVersionLabel: string | null
  activeConfigHash: string | null
  sourceConnection: VectorizationSourceConnectionSummary | null
  plan: VectorizationPlanSummary | null
  runner: VectorizationRunnerSummary | null
  recentRuns: VectorizationRunSummary[]
}

export type VectorizationPreviewSummary = {
  deploymentId: string
  syncState: string
  sourceDiscovery: unknown
  entityScope: unknown
  mappingConfig: unknown
  executionConfig: unknown
  reindexOptions: unknown
  indexedOutputHash: string | null
}

export type VectorizationRunnerTokenSummary = {
  registrationId: string
  runnerMode: string
  registrationToken: string
  tokenHint: string
  expiresAt: string
}

export function fetchVectorizationOverview(deploymentId: string) {
  return request<VectorizationOverviewSummary>(`/api/deployments/${deploymentId}/vectorization`)
}

export function fetchVectorizationPreview(deploymentId: string) {
  return request<VectorizationPreviewSummary>(`/api/deployments/${deploymentId}/vectorization/preview`)
}

export function upsertVectorizationConnection(
  deploymentId: string,
  payload: {
    name: string
    adapterType: string
    authMode: string
    connectionConfig: unknown
    secretReferences?: unknown
    discoverySummary?: unknown
  },
) {
  return request<VectorizationSourceConnectionSummary>(`/api/deployments/${deploymentId}/vectorization/connection`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function upsertVectorizationPlan(
  deploymentId: string,
  payload: {
    name: string
    runnerMode: string
    sourceConnectionId?: string | null
    entityScope?: unknown
    mappingConfig?: unknown
    executionConfig?: unknown
  },
) {
  return request<VectorizationPlanSummary>(`/api/deployments/${deploymentId}/vectorization/plan`, {
    method: 'PUT',
    body: JSON.stringify(payload),
  })
}

export function createVectorizationRun(
  deploymentId: string,
  payload: {
    reason: string
    entityTypes?: string[]
    note?: string
    executionOverrides?: unknown
  },
) {
  return request<VectorizationRunSummary>(`/api/deployments/${deploymentId}/vectorization/runs`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchVectorizationRunDetails(deploymentId: string, runId: string) {
  return request<VectorizationRunDetailsSummary>(`/api/deployments/${deploymentId}/vectorization/runs/${encodeURIComponent(runId)}`)
}

export function fetchVectorizationVerificationRuns(deploymentId: string) {
  return request<VectorizationVerificationRunSummary[]>(`/api/deployments/${deploymentId}/vectorization/verifications`)
}

export function createVectorizationVerificationRun(
  deploymentId: string,
  payload: {
    verificationType: string
    entityTypes?: string[]
    note?: string
    counterpartDeploymentId?: string
  },
) {
  return request<VectorizationVerificationRunSummary>(`/api/deployments/${deploymentId}/vectorization/verifications`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function fetchVectorizationVerificationRunDetails(deploymentId: string, verificationRunId: string) {
  return request<VectorizationVerificationRunDetailsSummary>(
    `/api/deployments/${deploymentId}/vectorization/verifications/${encodeURIComponent(verificationRunId)}`,
  )
}

export function pauseVectorizationRun(deploymentId: string, runId: string) {
  return request<VectorizationRunSummary>(`/api/deployments/${deploymentId}/vectorization/runs/${runId}/pause`, {
    method: 'POST',
  })
}

export function resumeVectorizationRun(deploymentId: string, runId: string) {
  return request<VectorizationRunSummary>(`/api/deployments/${deploymentId}/vectorization/runs/${runId}/resume`, {
    method: 'POST',
  })
}

export function cancelVectorizationRun(deploymentId: string, runId: string) {
  return request<VectorizationRunSummary>(`/api/deployments/${deploymentId}/vectorization/runs/${runId}/cancel`, {
    method: 'POST',
  })
}

export function retryVectorizationRun(deploymentId: string, runId: string) {
  return request<VectorizationRunSummary>(`/api/deployments/${deploymentId}/vectorization/runs/${runId}/retry`, {
    method: 'POST',
  })
}

export function updateVectorizationSyncState(
  deploymentId: string,
  payload: {
    action: string
    reason?: string
  },
) {
  return request<VectorizationPlanSummary>(`/api/deployments/${deploymentId}/vectorization/sync-state`, {
    method: 'POST',
    body: JSON.stringify(payload),
  })
}

export function rotateVectorizationRunnerToken(
  deploymentId: string,
  payload?: {
    validityHours?: number
    runnerMode?: string
  },
) {
  return request<VectorizationRunnerTokenSummary>(`/api/deployments/${deploymentId}/vectorization/runner/token`, {
    method: 'POST',
    body: JSON.stringify(payload ?? {}),
  })
}

export type CustomerTargetIntent = 'CUSTOMER_STAGING' | 'CUSTOMER_PRODUCTION'
export type CustomerOfferOperation =
  | 'TEMPLATE_SELECT' | 'BOOTSTRAP_CONFIGURATION' | 'BOOTSTRAP' | 'READ' | 'DRAFT_EDIT' | 'VERSION_PUBLISH'
  | 'BINDING_REPLACE' | 'BINDING_REVOKE'
  | 'CONVERSATION_HANDOVER_RECOVER'
  | 'INBOX_OPERATOR_ENROLL' | 'INBOX_OPERATOR_ROTATE' | 'INBOX_OPERATOR_DELIVER' | 'INBOX_OPERATOR_REVOKE'
  | 'SOURCE_DISCOVER' | 'SOURCE_PREVIEW' | 'SOURCE_INDEX' | 'SOURCE_REFRESH' | 'SOURCE_REMOVE'
  | 'APP_CONFIGURE' | 'DOMAIN_CONFIGURE' | 'AUTH_CONFIGURE' | 'APPLY' | 'VERIFY'
  | 'PROMOTION_PLAN' | 'PROMOTION_APPLY' | 'ACTIVATE' | 'ROLLBACK'
  | 'STAGING_RETAIN' | 'STAGING_EXTEND' | 'TARGET_RETIRE'
export type CustomerOfferSetting =
  | 'DEPLOYMENT_NAME' | 'APP_TITLE' | 'LOGO_ASSET_ID' | 'THEME_PROFILE_ID' | 'INITIAL_VIEW'
  | 'INTERACTION_PROFILE_ID' | 'AUTH_PROFILE_ID' | 'APP_DOMAIN' | 'DOCUMENT_AUDIENCE' | 'AI_STATE_STORAGE_MODE'
export type AiStateStorageMode = 'MANAGED_POSTGRES' | 'CUSTOMER_POSTGRES'
export type CustomerDocumentAudience = 'PUBLIC' | 'AUTHENTICATED'

export type CustomerOfferEntitlementSummary = {
  id: string
  offerId: string
  customerId: string
  ownerUserId: string
  status: 'INVITED' | 'ACTIVE' | 'REVOKED'
  revision: number
  expiresAt: string
}

export type CustomerEntitlementCommand = {
  expectedRevision: number
  operationKey: string
  reason: string
}

export type CustomerOfferReviewedLimits = {
  measuredPolicyRef: string
  activeStagingTargets: number
  replicas: number
  cpuMillis: number
  memoryMiB: number
  diskMiB: number
  databases: number
  indexes: number
  dependencies: number
  concurrentApplies: number
  stagingExpiryHours: number
  maxExtensionHours: number
  recoveryWindowHours: number
}

export type CustomerOfferTargetSummary = {
  id: string
  intent: CustomerTargetIntent
  readiness: string
  capabilities: CustomerOfferOperation[]
  limits: CustomerOfferReviewedLimits
  blockers: string[]
}

export type CustomerOfferBindingSlot = {
  id: string
  kind: 'CUSTOMER_S3' | 'CUSTOMER_IDENTITY' | 'CUSTOMER_AI_PROVIDER' | 'INBOX_OPERATOR' | 'CUSTOMER_AI_STATE' | 'EXTERNAL_SERVICE'
  supportedProfileIds: string[]
  pluginId: string | null
  installConfigField: string | null
}

export type CustomerOfferWorkspaceProfile = {
  id: string
  label: string
  interaction: Record<string, unknown>
  theme: Record<string, unknown> | null
  authentication: Record<string, unknown>
}

export type CustomerOfferSummary = {
  id: string
  name: string
  templateId: string
  templateVersionId: string
  fingerprint: string
  entitlement: CustomerOfferEntitlementSummary
  targets: CustomerOfferTargetSummary[]
  permissions: Array<{
    operation: CustomerOfferOperation
    staffAccess: 'VIEWER' | 'OPERATOR' | 'EDITOR' | 'ADMIN'
    targetIntents: CustomerTargetIntent[]
    settings: CustomerOfferSetting[]
    ownedBindingRequired: boolean
    admissionEvidenceRequired: boolean
  }>
  settings: Array<{
    setting: CustomerOfferSetting
    type: 'TEXT' | 'CHOICE'
    maxLength: number
    allowedValues: string[]
  }>
  bindingSlots: CustomerOfferBindingSlot[]
  workspaceProfiles: CustomerOfferWorkspaceProfile[]
  externalIntegrationProfiles: CustomerExternalIntegrationProfile[]
  documentAudiences: CustomerDocumentAudience[]
  blockers: string[]
}

export type CustomerDeploymentSummary = {
  deploymentId: string
  name: string
  environmentName: string
  status: string
  tenantId: string
  offerId: string | null
  bootstrapTargetProfileId: string
  offerFingerprint: string | null
  authorizationEntitlementRevision: number
  activeVersionId: string | null
  createdAt: string
}

export type CustomerDeploymentBootstrapRequest = {
  targetProfileId: string
  name: string
  expectedEntitlementRevision: number
  operationKey: string
  aiStateStorageMode?: AiStateStorageMode
}

export type CustomerDeploymentBootstrapResult = {
  deploymentId: string
  tenantId: string
  offerId: string
  offerFingerprint: string
  targetProfileId: string
  entitlementRevision: number
  creationStatus: string
  aiStateStorageMode?: AiStateStorageMode
}

export type CustomerExternalIntegrationProfile = {
  schemaVersion: 'loomai-external-integration-profile/v1'
  id: string
  bindingSlotId: string
  pluginId: string
  pluginVersionId: string
  manifestSha256: string
  targetProfileIds: string[]
  configFields: string[]
  secretFields: string[]
  endpointFields: string[]
  accountScopeFields: string[]
  allowedHosts: string[]
}

export type CustomerExternalIntegrationSummary = {
  id: string
  approvalId: string
  deploymentId: string
  versionId: string
  targetProfileId: string
  bindingSlotId: string
  selectedProfileId: string
  status: string
  revision: number
}

export type CustomerExternalIntegrationScope = {
  versionId: string
  targetProfileId: string
  bindingSlotId: string
  selectedProfileId: string
}

export type CustomerExternalIntegrationApprovalOption = CustomerExternalIntegrationScope & {
  id: string
  config: Record<string, string>
  accountScope: Record<string, string>
  reviewReference: string
}

export type CustomerExternalIntegrationBindRequest = CustomerExternalIntegrationScope & {
  approvalId: string
  expectedEntitlementRevision: number
  operationKey: string
  credentials: Record<string, string>
}

export type CustomerExternalIntegrationRevokeRequest = CustomerExternalIntegrationScope & {
  bindingId: string
  expectedBindingRevision: number
  expectedEntitlementRevision: number
  operationKey: string
}

export type CustomerAiStateStorageSummary = {
  bindingId: string
  customerId: string
  tenantId: string
  deploymentId: string
  targetProfileId: string
  versionId: string
  configHash: string
  mode: 'CUSTOMER_POSTGRES'
  lifecycle: 'RETAIN_EXTERNAL'
  migrationAuthorized: boolean
  fingerprint: string
  checkedAt: string
}

export type CustomerAiStateStorageBindRequest = {
  expectedEntitlementRevision: number
  operationKey: string
  targetProfileId: string
  bindingSlotId: string
  connection: {
    versionId: string
    host: string
    port: number
    databaseName: string
    runtimeSchema: string
    connectorSchema: string
    username: string
    password: string
    migrationAuthorized: boolean
  }
}

export type CustomerAiStateStorageBindResult = {
  offerId: string
  deploymentId: string
  targetProfileId: string
  bindingSlotId: string
  binding: CustomerAiStateStorageSummary
}

export type CustomerDeploymentApplyRequest = {
  versionId: string
  targetProfileId: string
  sourceArtifactId?: string
  operationKey: string
}

export type CustomerStagingConsumerActivationRequest = {
  consumerId: string
  releaseId: string
  expectedBindingRevision: number
  expectedEntitlementRevision: number
  operationKey: string
}

export type CustomerStagingConsumerCreateRequest = {
  consumerId: string
  displayName: string
  description?: string
  releaseId?: string
  expectedEntitlementRevision: number
  operationKey: string
}

export type CustomerDeploymentVersionPublishRequest = {
  draftId: string
  targetProfileId: string
  operationKey: string
}

export type CustomerDeploymentVersionPublishResult = {
  deploymentId: string
  versionId: string
  versionLabel: string
  configHash: string
  targetProfileId: string
}

export type CustomerGoLiveReadinessItem = {
  code: string
  category: string
  label: string
  phase: 'ACTIVATION' | 'POST_ACTIVATION'
  status: 'PASSED' | 'BLOCKED' | 'PENDING' | 'NOT_APPLICABLE'
  mandatory: boolean
  owner: string
  evidenceReference: string | null
  checkedAt: string | null
  expiresAt: string | null
  blocker: string | null
  nextAction: string | null
}

export type CustomerGoLiveReadinessSummary = {
  deploymentId: string
  offerId: string
  versionId: string
  releaseId: string
  targetProfileId: string
  candidateFingerprint: string | null
  consumerId: string
  expectedBindingRevision: number
  activationReady: boolean
  postActivationComplete: boolean
  blockers: string[]
  items: CustomerGoLiveReadinessItem[]
  projectedAt: string
}

export type CustomerPlacementEvidenceSummary = {
  id: string
  targetProfileId: string
  intent: CustomerTargetIntent
  profileFingerprint: string
  checkedAt: string
  expiresAt: string
}

export type CustomerDocumentStorageBindRequest = {
  expectedEntitlementRevision: number
  operationKey: string
  targetProfileId: string
  bindingSlotId: string
  selectedProfileId: string
  endpoint: string
  region: string
  bucket: string
  prefix?: string
  accessKey: string
  secretKey: string
  sessionToken?: string
  pathStyleAccess: boolean
  objectVersioningAvailable: boolean
}

export type CustomerDocumentStorageRevokeRequest = {
  expectedEntitlementRevision: number
  operationKey: string
  targetProfileId: string
  bindingSlotId: string
}

export type CustomerDocumentStorageBindingResult = {
  offerId: string
  deploymentId: string
  targetProfileId: string
  bindingSlotId: string
  selectedProfileId: string | null
  status: string
  binding: DocumentStorageBindingSummary | null
}

export type CustomerAdmissionReservationRequest = {
  targetProfileId: string
  versionId: string
  releaseId?: string
  operation: CustomerOfferOperation
  operationKey: string
  allocationId?: string
}

export type DeploymentOperationsStatus = {
  mode: 'DISABLED' | 'OBSERVE' | 'ENFORCE'
  manualDeploymentsAllowed: true
  serviceConfigured: boolean
  providerUsageMode: 'FUNDED' | 'TEAM_AUTHORIZED' | 'CUSTOMER_KEY'
  decisionSource: 'EXTERNAL_SERVICE'
}

export type CustomerAdmissionReservationSummary = {
  id: string
  deploymentId: string
  targetProfileId: string
  intent: CustomerTargetIntent
  operation: CustomerOfferOperation
  state: 'RESERVED' | 'PROVISIONING' | 'ACTIVE' | 'OUTCOME_UNKNOWN' | 'CLEANUP_FAILED' | 'RELEASED'
  revision: number
  expiresAt: string | null
  expiryState: 'CURRENT' | 'NOTICE_PENDING' | 'NOTICE_FAILED' | 'NOTIFIED' | 'CLAIMED' | 'BLOCKED' | 'HANDED_OFF' | 'RELEASED'
  keepUntil: string | null
}

export type CustomerStagingExtensionRequest = {
  targetProfileId: string
  allocationId: string
  expectedRevision: number
  operationKey: string
  reason: string
  keepAfterPromotion: boolean
}

export type CustomerTargetRetirementPlanRequest = {
  targetProfileId: string
  releaseIds: string[]
  drainDeadline: string
  retention: TargetRetirementRetention
  operationKey: string
  reason: string
}

export type CustomerTargetRetirementCommand = { requestFingerprint: string }

export type CustomerTargetRetirementSummary = {
  id: string
  deploymentId: string
  targetProfileId: string
  requestFingerprint: string
  state: TargetRetirementState
  step: TargetRetirementStep | null
  drainDeadline: string
  retention: TargetRetirementRetention
  attempt: number
  nextRetryAt: string | null
  errorCode: string | null
  blockers: string[]
  consumesCapacity: boolean
  customerCommandsAllowed: boolean
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  updatedAt: string
}

export type TargetRetirementState =
  | 'PLANNED' | 'QUEUED' | 'RUNNING' | 'WAITING' | 'RETAINED' | 'BLOCKED'
  | 'RETRYABLE_FAILURE' | 'CANCEL_REQUESTED' | 'CANCELLED' | 'COMPLETE'
export type TargetRetirementStep = 'DRAIN' | 'AUTHORITY' | 'INDEX' | 'RESOURCES' | 'DEPENDENCIES' | 'VERIFY' | 'CANCEL_DRAIN'
export type TargetRetirementParticipant = 'RUNTIME_DRAIN' | 'AUTHORITY' | 'INDEX' | 'DEPENDENCIES'
export type TargetRetirementConsumerExpectation = { consumerEntityId: string; expectedBindingRevision: number }
export type TargetRetirementRetention = {
  decision: 'RECLAIM' | 'RETAIN_UNTIL'
  expiresAt: string | null
  entitlementReference: string | null
  backupDecisionReference: string | null
}
export type TargetRetirementPlanRequest = {
  operationKey: string
  releaseIds: string[]
  consumers: TargetRetirementConsumerExpectation[]
  drainDeadline: string
  retention: TargetRetirementRetention
  reason: string
}
export type TargetRetirementCommand = { requestFingerprint: string }
export type TargetRetirementEvidence = {
  requestFingerprint: string
  fenceEpoch: number
  observedAt: string
  reference: string | null
  complete: boolean
  ingressBlocked: boolean
  inventoryComplete: boolean
  retentionApproved: boolean
  conversations: number | null
  confirmations: number | null
  humanWork: number | null
  backgroundWork: number | null
  durable: boolean
  blockers: string[]
}
export type TargetRetirementSummary = {
  id: string
  deploymentId: string
  targetProfileId: string
  customerId: string
  operationKey: string
  requestFingerprint: string
  state: TargetRetirementState
  step: TargetRetirementStep | null
  snapshot: {
    customerId: string
    tenantId: string
    deploymentId: string
    targetProfileId: string
    targetGeneration: string
    targetEpoch: number
    releases: Array<{ releaseId: string; versionId: string; generation: string }>
    resources: Array<{
      handleId: string
      releaseId: string
      providerType: DeploymentProviderType
      resourceKind: string
      providerResourceUuid: string
      serverUuid: string | null
      projectUuid: string | null
      environmentUuid: string | null
      destinationUuid: string | null
      providerName: string | null
      deploymentMarker: string | null
      generation: string
      providerIdentityFingerprint: string | null
      volumes: Array<{
        storageUuid: string
        type: string
        name: string
        mountPath: string | null
        hostPath: string | null
        generation: string
        preserved: boolean
      }>
      preserved: boolean
    }>
    consumers: TargetRetirementConsumerExpectation[]
  }
  drainDeadline: string
  retention: TargetRetirementRetention
  attempt: number
  nextRetryAt: string | null
  errorCode: string | null
  result: {
    effects: Record<string, { complete: boolean; evidenceReference: string; observedAt: string }>
    evidence: Partial<Record<TargetRetirementParticipant, TargetRetirementEvidence>>
    interlockEvidence: TargetRetirementEvidence | null
    blockers: string[]
  } | null
  consumesCapacity: boolean
  inFlightEffect: string | null
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  updatedAt: string
}

export type ManagedDependencySummary = {
  graphId: string
  deploymentId: string
  targetProfileId: string
  versionId: string
  releaseId: string | null
  specFingerprint: string
  bindingFingerprint: string
  revision: number
  status: string
  step: string
  failureCode: string | null
  attempt: number
  configurationRevision: number
  effectiveConfigurationRevision: number
  services: Array<{ slot: string; status: string; baseUrl: string | null; accountId: string; bindingId: string }>
  operators: Array<{
    id: string
    displayName: string
    slot: string
    status: string
    credentialRevision: number
    delivered: boolean
    effectiveAt: string | null
  }>
}

function customerOfferPath(offerId: string) {
  return `/api/customer-self-service/catalogue/${encodeURIComponent(offerId)}`
}

function customerOfferDeploymentPath(offerId: string, deploymentId: string) {
  return `${customerOfferPath(offerId)}/deployments/${encodeURIComponent(deploymentId)}`
}

function deploymentTargetPath(deploymentId: string, targetProfileId: string) {
  return `/api/deployments/${encodeURIComponent(deploymentId)}/targets/${encodeURIComponent(targetProfileId)}`
}

export function fetchCustomerSelfServiceCatalogue() {
  return request<CustomerOfferSummary[]>('/api/customer-self-service/catalogue')
}

export function fetchCustomerSelfServiceOffer(offerId: string) {
  return request<CustomerOfferSummary>(customerOfferPath(offerId))
}

export function fetchCustomerSelfServiceInvitations() {
  return request<CustomerOfferEntitlementSummary[]>('/api/customer-self-service/invitations')
}

export function acceptCustomerSelfServiceInvitation(entitlementId: string, payload: CustomerEntitlementCommand) {
  return request<CustomerOfferEntitlementSummary>(
    `/api/customer-self-service/invitations/${encodeURIComponent(entitlementId)}/accept`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchCustomerDeploymentPortfolio() {
  return request<CustomerDeploymentSummary[]>('/api/customer-self-service/deployments')
}

export type CustomerEnvironmentQuotaSummary = {
  customerId: string
  limit: number | null
  used: number
  available: number | null
  environments: Array<{
    deploymentId: string
    deploymentName: string
    targetProfileId: string
    environment: string | null
    ownedResourcesPresent: boolean
  }>
}

export function fetchCustomerEnvironmentQuota() {
  return request<CustomerEnvironmentQuotaSummary>('/api/customer-self-service/infrastructure-quota')
}

export function bootstrapCustomerDeployment(offerId: string, payload: CustomerDeploymentBootstrapRequest) {
  return request<CustomerDeploymentBootstrapResult>(`${customerOfferPath(offerId)}/deployments`, {
    method: 'POST', body: JSON.stringify(payload),
  })
}

export function bindCustomerExternalIntegration(
  offerId: string, deploymentId: string, payload: CustomerExternalIntegrationBindRequest,
) {
  return request<CustomerExternalIntegrationSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/external-integrations/bind`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function revokeCustomerExternalIntegration(
  offerId: string, deploymentId: string, payload: CustomerExternalIntegrationRevokeRequest,
) {
  return request<CustomerExternalIntegrationSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/external-integrations/revoke`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchCustomerExternalIntegration(
  offerId: string, deploymentId: string, scope: CustomerExternalIntegrationScope,
) {
  const params = new URLSearchParams(scope)
  return request<CustomerExternalIntegrationSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/external-integrations?${params.toString()}`,
  )
}

export function fetchCustomerExternalIntegrationApprovals(
  offerId: string, deploymentId: string, scope: CustomerExternalIntegrationScope,
) {
  return request<CustomerExternalIntegrationApprovalOption[]>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/external-integrations/approvals?${new URLSearchParams(scope)}`,
  )
}

export function bindCustomerAiStateStorage(
  offerId: string, deploymentId: string, payload: CustomerAiStateStorageBindRequest,
) {
  return request<CustomerAiStateStorageBindResult>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/ai-state-storage-binding`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchCustomerAiStateStorage(
  offerId: string, deploymentId: string, scope: Omit<CustomerExternalIntegrationScope, 'selectedProfileId'>,
) {
  const params = new URLSearchParams(scope)
  return request<CustomerAiStateStorageSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/ai-state-storage-binding?${params.toString()}`,
  )
}

export function publishCustomerDeploymentVersion(
  offerId: string, deploymentId: string, payload: CustomerDeploymentVersionPublishRequest,
) {
  return request<CustomerDeploymentVersionPublishResult>(`${customerOfferDeploymentPath(offerId, deploymentId)}/versions`, {
    method: 'POST', body: JSON.stringify(payload),
  })
}

export function applyCustomerDeploymentStagingVersion(
  offerId: string, deploymentId: string, payload: CustomerDeploymentApplyRequest,
) {
  return request<DeploymentReleaseSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/staging-releases`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function activateCustomerDeploymentStagingConsumer(
  offerId: string, deploymentId: string, payload: CustomerStagingConsumerActivationRequest,
) {
  return request<PlatformConsumerSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/staging-consumer-activations`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function createCustomerDeploymentStagingConsumer(
  offerId: string, deploymentId: string, payload: CustomerStagingConsumerCreateRequest,
) {
  return request<PlatformConsumerSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/staging-consumer-assignments`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchCustomerDeploymentGoLiveReadiness(
  offerId: string, deploymentId: string, releaseId: string, consumerId: string,
) {
  const params = new URLSearchParams({ releaseId, consumerId })
  return request<CustomerGoLiveReadinessSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/go-live-readiness?${params.toString()}`,
  )
}

export function fetchSelfHostedUpdates(signal?: AbortSignal) {
  return request<{
    current: string
    previous: string | null
    candidate: string | null
    checkedAt: string
    operation: string
    installedImages: Record<string, string>
    candidateImages: Record<string, string>
  }>('/api/self-hosted/updates', { signal })
}

export function fetchDeploymentOperationsStatus() {
  return request<DeploymentOperationsStatus>('/api/deployment-operations/status')
}

export function probeCustomerOfferTargetPlacement(offerId: string, targetProfileId: string) {
  return request<CustomerPlacementEvidenceSummary>(
    `${customerOfferPath(offerId)}/targets/${encodeURIComponent(targetProfileId)}/placement-evidence`,
    { method: 'POST' },
  )
}

export function bindCustomerDocumentStorage(
  offerId: string, deploymentId: string, payload: CustomerDocumentStorageBindRequest,
) {
  return request<CustomerDocumentStorageBindingResult>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/document-storage-binding`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function revokeCustomerDocumentStorage(
  offerId: string, deploymentId: string, payload: CustomerDocumentStorageRevokeRequest,
) {
  return request<CustomerDocumentStorageBindingResult>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/document-storage-binding/revoke`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function reserveCustomerDeploymentAdmission(
  offerId: string, deploymentId: string, payload: CustomerAdmissionReservationRequest,
) {
  return request<CustomerAdmissionReservationSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function fetchCustomerDeploymentAdmission(offerId: string, deploymentId: string, reservationId: string) {
  return request<CustomerAdmissionReservationSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}`,
  )
}

export function fetchCustomerDeploymentAdmissions(
  offerId: string, deploymentId: string, targetProfileId: string,
) {
  return request<CustomerAdmissionReservationSummary[]>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations?targetProfileId=${encodeURIComponent(targetProfileId)}`,
  )
}

export function extendCustomerDeploymentStaging(
  offerId: string, deploymentId: string, payload: CustomerStagingExtensionRequest,
) {
  return request<CustomerAdmissionReservationSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/staging-lifecycle/extensions`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

function customerRetirementPath(offerId: string, deploymentId: string) {
  return `${customerOfferDeploymentPath(offerId, deploymentId)}/retirements`
}

export function planCustomerTargetRetirement(
  offerId: string, deploymentId: string, payload: CustomerTargetRetirementPlanRequest,
) {
  return request<CustomerTargetRetirementSummary>(`${customerRetirementPath(offerId, deploymentId)}/plan`, {
    method: 'POST', body: JSON.stringify(payload),
  })
}

export function fetchCustomerTargetRetirements(
  offerId: string, deploymentId: string, targetProfileId: string,
) {
  return request<CustomerTargetRetirementSummary[]>(
    `${customerRetirementPath(offerId, deploymentId)}?targetProfileId=${encodeURIComponent(targetProfileId)}`,
  )
}

export function fetchCustomerTargetRetirement(offerId: string, deploymentId: string, operationId: string) {
  return request<CustomerTargetRetirementSummary>(
    `${customerRetirementPath(offerId, deploymentId)}/${encodeURIComponent(operationId)}`,
  )
}

function customerTargetRetirementCommand(
  offerId: string, deploymentId: string, operationId: string,
  command: 'execute' | 'retry' | 'cancel', payload: CustomerTargetRetirementCommand,
) {
  return request<CustomerTargetRetirementSummary>(
    `${customerRetirementPath(offerId, deploymentId)}/${encodeURIComponent(operationId)}/${command}`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function executeCustomerTargetRetirement(
  offerId: string, deploymentId: string, operationId: string, payload: CustomerTargetRetirementCommand,
) {
  return customerTargetRetirementCommand(offerId, deploymentId, operationId, 'execute', payload)
}

export function retryCustomerTargetRetirement(
  offerId: string, deploymentId: string, operationId: string, payload: CustomerTargetRetirementCommand,
) {
  return customerTargetRetirementCommand(offerId, deploymentId, operationId, 'retry', payload)
}

export function cancelCustomerTargetRetirement(
  offerId: string, deploymentId: string, operationId: string, payload: CustomerTargetRetirementCommand,
) {
  return customerTargetRetirementCommand(offerId, deploymentId, operationId, 'cancel', payload)
}

export function planTargetRetirement(deploymentId: string, targetProfileId: string, payload: TargetRetirementPlanRequest) {
  return request<TargetRetirementSummary>(`${deploymentTargetPath(deploymentId, targetProfileId)}/retirements/plan`, {
    method: 'POST', body: JSON.stringify(payload),
  })
}

export function fetchTargetRetirements(deploymentId: string, targetProfileId: string) {
  return request<TargetRetirementSummary[]>(`${deploymentTargetPath(deploymentId, targetProfileId)}/retirements`)
}

export function fetchTargetRetirement(deploymentId: string, targetProfileId: string, operationId: string) {
  return request<TargetRetirementSummary>(
    `${deploymentTargetPath(deploymentId, targetProfileId)}/retirements/${encodeURIComponent(operationId)}`,
  )
}

function targetRetirementCommand(
  deploymentId: string, targetProfileId: string, operationId: string,
  command: 'execute' | 'retry' | 'cancel', payload: TargetRetirementCommand,
) {
  return request<TargetRetirementSummary>(
    `${deploymentTargetPath(deploymentId, targetProfileId)}/retirements/${encodeURIComponent(operationId)}/${command}`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function executeTargetRetirement(
  deploymentId: string, targetProfileId: string, operationId: string, payload: TargetRetirementCommand,
) {
  return targetRetirementCommand(deploymentId, targetProfileId, operationId, 'execute', payload)
}

export function retryTargetRetirement(
  deploymentId: string, targetProfileId: string, operationId: string, payload: TargetRetirementCommand,
) {
  return targetRetirementCommand(deploymentId, targetProfileId, operationId, 'retry', payload)
}

export function cancelTargetRetirement(
  deploymentId: string, targetProfileId: string, operationId: string, payload: TargetRetirementCommand,
) {
  return targetRetirementCommand(deploymentId, targetProfileId, operationId, 'cancel', payload)
}

export function fetchManagedDependencies(deploymentId: string, targetProfileId: string) {
  return request<ManagedDependencySummary>(`${deploymentTargetPath(deploymentId, targetProfileId)}/managed-dependencies`)
}

export type CustomerUnusedDraftWorkspaceExpectation = {
  installationEntityId: string
  expectedRowVersion: number
}

export type CustomerUnusedConsumerDetachment = {
  consumerEntityId: string
  expectedBindingRevision: number
  draftWorkspaces: CustomerUnusedDraftWorkspaceExpectation[] | null
}

export type CustomerUnusedConsumerDetachmentReceipt = {
  consumerEntityId: string
  fromBindingRevision: number
  toBindingRevision: number
  historyId: string
  operationKey: string
  preservedDraftWorkspaces: CustomerUnusedDraftWorkspaceExpectation[]
}

export type CustomerKnownNoEffectSettlementPlanRequest = { operationKey: string; reason: string }

export type CustomerKnownNoEffectSettlementCommand = {
  fence: { reservationId: string; revision: number; generation: string }
  operationKey: string
  manifestFingerprint: string
  versionId: string
  versionConfigHash: string
  bindingFingerprint: string
  failedReleases: Array<{
    releaseId: string
    authorizationOperationKey: string
    authorizationRequestFingerprint: string
  }>
  reason: string
  consumerDetachments: CustomerUnusedConsumerDetachment[]
}

export type CustomerKnownNoEffectSettlementPlan = {
  command: CustomerKnownNoEffectSettlementCommand
  proofFingerprint: string
}

export type CustomerKnownNoEffectSettlementSummary = {
  id: string
  reservationId: string
  generation: string
  fromRevision: number
  revision: number
  deploymentId: string
  targetProfileId: string
  outcome: 'SETTLED_KNOWN_NO_EFFECT'
  reclamationPerformed: boolean
  settledAt: string
  failedReleaseIds: string[]
  consumerDetachments: CustomerUnusedConsumerDetachmentReceipt[]
}

export function planCustomerKnownNoEffectSettlement(
  offerId: string, deploymentId: string, reservationId: string, payload: CustomerKnownNoEffectSettlementPlanRequest,
) {
  return request<CustomerKnownNoEffectSettlementPlan>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/known-no-effect-plan`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function settleCustomerKnownNoEffectReservation(
  offerId: string, deploymentId: string, reservationId: string, command: CustomerKnownNoEffectSettlementCommand,
) {
  return request<CustomerKnownNoEffectSettlementSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/settle-known-no-effect`,
    { method: 'POST', body: JSON.stringify(command) },
  )
}

export type CustomerStagingConsumerDraftWorkspaceExpectation = CustomerUnusedDraftWorkspaceExpectation

export type CustomerStagingConsumerConfigurationRequest = {
  consumerId: string
  expectedBindingRevision: number
  targetProfileId: string
  operationKey: string
  expectedDraftWorkspaces: CustomerStagingConsumerDraftWorkspaceExpectation[]
}

export function configureCustomerDeploymentStagingConsumer(
  offerId: string, deploymentId: string, payload: CustomerStagingConsumerConfigurationRequest,
) {
  return request<PlatformConsumerSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/staging-consumer-configurations`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export type CustomerPreparedFailureRecoveryPlanRequest = { releaseId: string; operationKey: string; reason: string }

export type CustomerPreparedFailureRecoveryCommand = CustomerPreparedFailureRecoveryPlanRequest & {
  fence: { reservationId: string; revision: number; generation: string }
  proofFingerprint: string
}

export type CustomerPreparedFailureRecoveryPlan = { command: CustomerPreparedFailureRecoveryCommand; boundary: string }

export type CustomerPreparedFailureRecoverySummary = {
  receiptId: string
  reservationId: string
  generation: string
  fromRevision: number
  revision: number
  releaseId: string
  state: 'RESERVED'
  retainedAllocationIds: string[]
  providerRetryPerformed: boolean
  financialMutationPerformed: boolean
  recoveredAt: string
}

export function planCustomerPreparedFailureRecovery(
  offerId: string, deploymentId: string, reservationId: string, payload: CustomerPreparedFailureRecoveryPlanRequest,
) {
  return request<CustomerPreparedFailureRecoveryPlan>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/prepared-failure-recovery-plan`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function recoverCustomerPreparedFailure(
  offerId: string, deploymentId: string, reservationId: string, command: CustomerPreparedFailureRecoveryCommand,
) {
  return request<CustomerPreparedFailureRecoverySummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/recover-prepared-failure`,
    { method: 'POST', body: JSON.stringify(command) },
  )
}

export type CustomerFailedApplyRetryPlanRequest = CustomerPreparedFailureRecoveryPlanRequest & { acceptOwnedServiceRedeploy: true }
export type CustomerFailedApplyRetryCommand = CustomerPreparedFailureRecoveryCommand & { acceptOwnedServiceRedeploy: true }
export type CustomerFailedApplyRetryPlan = {
  command: CustomerFailedApplyRetryCommand
  boundary: string
  redeployedServiceRoles: string[]
}
export type CustomerFailedApplyRetrySummary = {
  receiptId: string
  reservationId: string
  generation: string
  fromRevision: number
  revision: number
  releaseId: string
  status: 'APPLY_REQUESTED'
  financialMutationPerformed: boolean
  retainedAllocationIds: string[]
  authorizedAt: string
}

export function planCustomerFailedApplyRetry(
  offerId: string, deploymentId: string, reservationId: string, payload: CustomerFailedApplyRetryPlanRequest,
) {
  return request<CustomerFailedApplyRetryPlan>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/failed-apply-retry-plan`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function retryCustomerFailedApply(
  offerId: string, deploymentId: string, reservationId: string, command: CustomerFailedApplyRetryCommand,
) {
  return request<CustomerFailedApplyRetrySummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/retry-failed-apply`,
    { method: 'POST', body: JSON.stringify(command) },
  )
}

export type CustomerPostProvisionResumePlanRequest = CustomerPreparedFailureRecoveryPlanRequest & { acceptRemainingDependencyProvisioning: true }
export type CustomerPostProvisionResumeCommand = CustomerPreparedFailureRecoveryCommand & { acceptRemainingDependencyProvisioning: true }
export type CustomerPostProvisionResumePlan = {
  command: CustomerPostProvisionResumeCommand
  boundary: string
  remainingPhases: string[]
  runtimeRedeployRequired: boolean
  retainedAllocationIds: string[]
}
export type CustomerPostProvisionResumeSummary = CustomerFailedApplyRetrySummary & { runtimeRedeployRequired: boolean }

export function planCustomerPostProvisionResume(
  offerId: string, deploymentId: string, reservationId: string, payload: CustomerPostProvisionResumePlanRequest,
) {
  return request<CustomerPostProvisionResumePlan>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/post-provision-resume-plan`,
    { method: 'POST', body: JSON.stringify(payload) },
  )
}

export function resumeCustomerPostProvisioning(
  offerId: string, deploymentId: string, reservationId: string, command: CustomerPostProvisionResumeCommand,
) {
  return request<CustomerPostProvisionResumeSummary>(
    `${customerOfferDeploymentPath(offerId, deploymentId)}/admission-reservations/${encodeURIComponent(reservationId)}/resume-post-provisioning`,
    { method: 'POST', body: JSON.stringify(command) },
  )
}

export type DeploymentDeskStatus = {
  available: boolean
  bindingId: string | null
  status: 'NOT_ENABLED' | 'PREPARING' | 'APPLYING' | 'ENABLED' | 'FAILED'
  versionId: string | null
  releaseId: string | null
  portalUrl: string | null
  errorMessage: string | null
}

export function fetchDeploymentDesk(target: DeploymentTargetReference) {
  return request<DeploymentDeskStatus>(`/api/deployments/${encodeURIComponent(target.deploymentId)}/desk?${new URLSearchParams({
    targetProfileId: target.targetProfileId, releaseId: target.releaseId,
  })}`)
}

export function enableDeploymentDesk(target: DeploymentTargetReference, operationKey: string, enableReviews = false) {
  return request<DeploymentDeskStatus>(`/api/deployments/${encodeURIComponent(target.deploymentId)}/desk/enable`, {
    method: 'POST', headers: { 'Idempotency-Key': operationKey },
    body: JSON.stringify({ targetProfileId: target.targetProfileId, releaseId: target.releaseId, operationKey, enableReviews }),
  })
}

export type AiBehaviourGroupKey = 'tone' | 'answerBreadth' | 'answerLength' | 'nextSteps'
export type AiBehaviourSelections = Partial<Record<AiBehaviourGroupKey, string>>
export type AiBehaviourProfile = { presetId: string; revision: number; instructions: string }
export type AiBehaviourMetadata = {
  schemaVersion: 'loomai-ai-behaviour-v1'
  revision: number
} & Partial<Record<AiBehaviourGroupKey, AiBehaviourProfile>>
export type AiBehaviourCatalogue = {
  schemaVersion: 'loomai-ai-behaviour-v1'
  revision: number
  defaults: Record<AiBehaviourGroupKey, string>
  groups: Array<{
    key: AiBehaviourGroupKey
    label: string
    options: Array<{ id: string; label: string; description: string; instructions: string; examples?: string[] }>
  }>
}
export type AiBehaviourComposition = {
  promptConfig: Record<string, unknown>
  effectivePromptConfig: Record<string, unknown>
  changes: Array<{ key: string; before: unknown; after: unknown }>
  customInstructionsPreserved: boolean
}

export function fetchDeploymentAiBehaviourProfiles() {
  return request<AiBehaviourCatalogue>('/api/deployment-ai-behaviour-profiles')
}

export function composeDeploymentAiBehaviour(
  deploymentId: string,
  payload: { promptConfig: Record<string, unknown>; selections?: AiBehaviourSelections },
) {
  return request<AiBehaviourComposition>(`/api/deployments/${encodeURIComponent(deploymentId)}/ai-behaviour/compose`, {
    method: 'POST', body: stringifyExactJson(payload),
  }, 'default', parseExactJson)
}

export type SelfHostedCatalogue = {
  templates: Array<{ code: string; pluginId: string | null; pluginVersion: string | null; templateId: string }>
  targets: Array<{ id: string; environment: string; registered: boolean }>
}

export function fetchSelfHostedCatalogue() {
  return request<SelfHostedCatalogue>('/api/self-hosted/catalogue')
}

export function createSelfHostedBrain(payload: { name: string; templateCode: string }) {
  return request<DeploymentSummary>('/api/self-hosted/brains', { method: 'POST', body: JSON.stringify(payload) })
}
