import { deploymentEnumLabel, deploymentTerm } from '../deploymentTerminology'
import { BrainSetupChecks } from '../brain/BrainSetupChecks'
import { KnowledgeRetrievalSettings } from '../components/KnowledgeRetrievalSettings'
import { useBrainSetupChecks } from '../brain/setupChecks'
import { ConfigurationDetails, ConfigurationSurface } from '../components/ConfigurationSurface'
import SaveRoundedIcon from '@mui/icons-material/SaveRounded'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Checkbox,
  Chip,
  Divider,
  FormControlLabel,
  Grid,
  List,
  ListItem,
  ListItemButton,
  ListItemIcon,
  ListItemText,
  MenuItem,
  Stack,
  Tab,
  Tabs,
  TextField,
  Typography,
} from '@mui/material'
import StorageOutlined from '@mui/icons-material/StorageOutlined'
import AutoAwesomeOutlined from '@mui/icons-material/AutoAwesomeOutlined'
import CableOutlined from '@mui/icons-material/CableOutlined'
import ShieldOutlined from '@mui/icons-material/ShieldOutlined'
import AccountTreeOutlined from '@mui/icons-material/AccountTreeOutlined'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useLocation } from 'react-router-dom'
import {
  fetchDeploymentProviderConnectivity,
  fetchDeploymentDraft,
  fetchDeploymentWorkspace,
  fetchDeploymentSecretUsage,
  probeDeploymentProviderConnectivity,
  updateDeploymentDraft,
  validateDeploymentDraft,
  type DeploymentSecretResolutionSummary,
  type DeploymentSummary,
  type DeploymentSecretUsageItemSummary,
  type DeploymentDraftResponse,
  type DeploymentWorkspaceSummary,
} from '../api/platformApi'
import { useBrainEditor, useOptionalBrainWorkspace } from '../brain/BrainWorkspaceContext'
import { brainAdvancedSections } from '../brain/brainNavigation'
import { DeploymentProviderOperationsPanel } from '../components/DeploymentProviderOperationsPanel'
import { CustomerExistingVectorBinding } from '../components/customer/CustomerExistingVectorBinding'
import { useDeploymentWorkspace } from '../workspace/DeploymentWorkspaceContext'
import { useDeploymentWorkspaceEditorState } from '../workspace/useDeploymentWorkspaceEditorState'

type RetrievalField = {
  path: string[]; label: string; help: string; kind: 'enum' | 'boolean' | 'number'
  options?: Array<{ value: string; label: string }>; min?: number; max?: number
}
const RETRIEVAL_FIELDS = {
  ragCooperationMode: { path: ['readActionResolution', 'ragCooperationMode'], label: 'How tools and knowledge work together', kind: 'enum',
    help: 'Applies when resolving read tools. It does not force knowledge search for every message or change access permissions.',
    options: [
      { value: 'RAG_IF_ACTIONS_INSUFFICIENT', label: 'Automatic - search when needed' },
      { value: 'PARALLEL_ACTIONS_AND_RAG', label: 'Read tools + knowledge' },
      { value: 'NONE', label: 'Read tools independently' },
    ] },
  retrievalFanoutEnabled: { path: ['rag', 'fanoutEnabled'], label: 'Search across multiple knowledge sources', kind: 'boolean',
    help: 'Allow bounded search across authorized sources. This does not add sources or broaden customer access.' },
  retrievalMaxSpaces: { path: ['rag', 'maxSpaces'], label: 'Maximum knowledge sources per search', kind: 'number', min: 1, max: 12,
    help: '1-12 sources. Used when multi-source search is enabled; more sources can increase latency and cost.' },
  readPlanningMode: { path: ['readActionResolution', 'planningMode'], label: 'Read-tool planning', kind: 'enum',
    help: 'Controls additional read-tool planning, not write actions or their confirmation rules.',
    options: [ { value: 'OFF', label: 'Off - no read-resolution planning' },
      { value: 'SINGLE_PASS', label: 'Single pass' }, { value: 'ITERATIVE', label: 'Iterative - plan with returned results' } ] },
  readMaxIterations: { path: ['readActionResolution', 'maxIterations'], label: 'Maximum read-planning rounds', kind: 'number', min: 1, max: 5,
    help: '1-5 rounds for iterative planning, within the existing request and provider budgets.' },
  readMaxPlannerContextChars: { path: ['readActionResolution', 'maxPlannerContextChars'], label: 'Planner context limit (characters)', kind: 'number', min: 1, max: 2147483647,
    help: 'Limits context prepared for read planning. Provider token limits still apply.' },
  readMaxActionEvidenceChars: { path: ['readActionResolution', 'maxActionEvidenceCharsPerAction'], label: 'Evidence limit per tool (characters)', kind: 'number', min: 1, max: 2147483647,
    help: 'Limits prepared evidence from each read tool; it does not grant access to raw or unapproved fields.' },
  readMaxActionEvidenceItems: { path: ['readActionResolution', 'maxActionEvidenceItems'], label: 'Maximum evidence items', kind: 'number', min: 1, max: 100,
    help: '1-100 evidence items in read-planning context. Larger budgets may increase model usage.' },
  retrievalSourceSelectionRequired: { path: ['vectorSpaceSelectionRequired'], label: 'Require planner source selection', kind: 'boolean',
    help: 'Require the AI planner to identify a knowledge source when retrieval needs one. This never asks your customer to supply an internal domain.' },
  retrievalKnowledgeOverviewEnabled: { path: ['knowledgeBaseOverviewEnabled'], label: 'Include knowledge overview for planning', kind: 'boolean',
    help: 'Give the planner the available knowledge-source overview. Source authorization remains enforced.' },
} satisfies Record<string, RetrievalField>
type RetrievalFormKey = keyof typeof RETRIEVAL_FIELDS
const retrievalFormKeys = Object.keys(RETRIEVAL_FIELDS) as RetrievalFormKey[]

function readRetrievalForm(config: unknown): Record<RetrievalFormKey, string> {
  const executor = isRecord(config) && isRecord(config.orchestrationModeOverrides)
    && isRecord(config.orchestrationModeOverrides.executor) ? config.orchestrationModeOverrides.executor : {}
  return Object.fromEntries(retrievalFormKeys.map(key => {
    const value = RETRIEVAL_FIELDS[key].path.reduce<unknown>((node, part) => isRecord(node) ? node[part] : undefined, executor)
    return [key, value == null ? '' : typeof value === 'object' ? JSON.stringify(value) : String(value)]
  })) as Record<RetrievalFormKey, string>
}

function applyRetrievalForm(executor: Record<string, unknown>, form: Record<RetrievalFormKey, string>) {
  for (const key of retrievalFormKeys) {
    const field = RETRIEVAL_FIELDS[key]
    let parent = executor
    for (const part of field.path.slice(0, -1)) {
      if (!isRecord(parent[part])) parent[part] = {}
      parent = parent[part] as Record<string, unknown>
    }
    const name = field.path[field.path.length - 1]
    const value = form[key].trim()
    if (!value) delete parent[name]
    else parent[name] = field.kind === 'number' ? Number(value)
      : field.kind === 'boolean' && ['true', 'false'].includes(value) ? value === 'true' : value
  }
}

function retrievalInputError(key: RetrievalFormKey, value: string): string | null {
  const field: RetrievalField = RETRIEVAL_FIELDS[key]
  if (field.kind !== 'number' || !value.trim()) return null
  const number = Number(value)
  return Number.isInteger(number) && number >= field.min! && number <= field.max!
    ? null : `Enter a whole number from ${field.min} to ${field.max}, or leave blank to inherit.`
}

type ProviderFormState = Record<RetrievalFormKey, string> & {
  knowledgeRetrieval: string
  llmProvider: string
  embeddingProvider: string
  vectorStrategy: string
  vectorProvisioningMode: string
  vectorStoragePosture: string
  runtimeProfile: string
  connectorProfile: string
  connectorPlacement: string
  enableFallback: boolean
  orchestrationLlmProvider: string
  orchestrationModel: string
  orchestrationTemperature: string
  orchestrationMaxTokens: string
  orchestrationTimeout: string
  decisionRecoveryMaxRepairRounds: string
  decisionRecoveryRepairAdmissionTimeoutMs: string
  semanticRecoveryExtractionFailure: string
  semanticRecoveryMissingTarget: string
  semanticRecoveryMissingVectorSpace: string
  semanticRecoveryInvalidVectorSpace: string
  semanticRecoveryUnknownAction: string
  semanticRecoveryActionDomainMismatch: string
  semanticRecoveryAdvancedNoEvidence: string
  generationLlmProvider: string
  generationModel: string
  generationTemperature: string
  generationMaxTokens: string
  generationTimeout: string
  openaiValidateOnStartup: boolean
  openaiBaseUrl: string
  openaiModel: string
  openaiEmbeddingModel: string
  openaiEmbeddingDimensions: string
  openaiMaxTokens: string
  openaiTemperature: string
  openaiTimeout: string
  openaiPriority: string
  anthropicBaseUrl: string
  anthropicModel: string
  anthropicMaxTokens: string
  anthropicTemperature: string
  anthropicTimeout: string
  anthropicPriority: string
  azureValidateOnStartup: boolean
  azureEndpoint: string
  azureDeploymentName: string
  azureEmbeddingDeploymentName: string
  azureApiVersion: string
  azureTimeout: string
  azurePriority: string
  cohereValidateOnStartup: boolean
  cohereBaseUrl: string
  cohereModel: string
  cohereEmbeddingModel: string
  cohereMaxTokens: string
  cohereTemperature: string
  cohereTimeout: string
  coherePriority: string
  geminiValidateOnStartup: boolean
  geminiBaseUrl: string
  geminiModel: string
  geminiEmbeddingModel: string
  geminiMaxTokens: string
  geminiTemperature: string
  geminiTimeout: string
  geminiPriority: string
  onnxModelAlias: string
  onnxModelPath: string
  onnxTokenizerPath: string
  onnxMaxSequenceLength: string
  onnxUseGpu: boolean
  qdrantHost: string
  qdrantPort: string
  qdrantGrpcPort: string
  qdrantTimeout: string
  qdrantPreferGrpc: boolean
  qdrantCollectionPrefix: string
  qdrantManagedCollectionsEnabled: boolean
  qdrantCloudAccountId: string
  qdrantCloudProviderId: string
  qdrantCloudRegionId: string
  qdrantCloudPackageId: string
  qdrantCloudClusterNameOverride: string
  pineconeEnvironment: string
  pineconeIndexName: string
  pineconeProjectId: string
  pineconeApiHost: string
  pineconeDimensions: string
  pineconeNamespacePrefix: string
  pineconeManagedIndexEnabled: boolean
  pineconeCloud: string
  pineconeRegion: string
  pineconeMetric: string
  pineconeDeletionProtectionEnabled: boolean
  weaviateScheme: string
  weaviateHost: string
  weaviatePort: string
  weaviateTimeout: string
  weaviateConsistencyLevelStrong: boolean
  weaviateClassPrefix: string
  weaviateTenantName: string
  weaviateNativeMultiTenancyEnabled: boolean
  milvusHost: string
  milvusPort: string
  milvusDatabaseName: string
  milvusTimeout: string
  milvusSecure: boolean
  milvusFlushOnWrite: boolean
  milvusCollectionPrefix: string
  milvusExternalConnection?: {
    host: string
    port: string
    secure: boolean
    storagePosture: string
  }
  zillizCloudProjectId: string
  zillizCloudRegionId: string
  zillizCloudClusterPlan: string
  zillizCloudCuType: string
  zillizCloudCuSize: string
  zillizCloudClusterNameOverride: string
}

type SummaryItem = {
  label: string
  value: string
}

type ManagedVectorDraftSummary = {
  enabled: boolean
  mode: string
  targets: string[]
  message: string
}

type VendorSetupGuide = {
  key: string
  severity: 'info' | 'warning' | 'success'
  title: string
  lines: string[]
}

type SharedVectorHandlePreview = {
  severity: 'info' | 'warning' | 'success'
  title: string
  lines: string[]
}

const DEFAULT_PROVIDER_FORM_STATE: ProviderFormState = {
  knowledgeRetrieval: '',
  ...readRetrievalForm({}),
  llmProvider: 'openai',
  embeddingProvider: 'openai',
  vectorStrategy: 'lucene',
  vectorProvisioningMode: 'LOCAL_MANAGED',
  vectorStoragePosture: 'EMBEDDED',
  runtimeProfile: 'runtime-managed',
  connectorProfile: 'connector-hosted',
  connectorPlacement: 'SEPARATE',
  enableFallback: false,
  orchestrationLlmProvider: '',
  orchestrationModel: '',
  orchestrationTemperature: '',
  orchestrationMaxTokens: '',
  orchestrationTimeout: '',
  decisionRecoveryMaxRepairRounds: '3',
  decisionRecoveryRepairAdmissionTimeoutMs: '30000',
  semanticRecoveryExtractionFailure: 'LLM_REPAIR_THEN_CONTEXT_ANSWER',
  semanticRecoveryMissingTarget: 'LLM_REPAIR_THEN_CLARIFY',
  semanticRecoveryMissingVectorSpace: 'LLM_REPAIR_THEN_CONTEXT_ANSWER',
  semanticRecoveryInvalidVectorSpace: 'LLM_REPAIR_THEN_CONTEXT_ANSWER',
  semanticRecoveryUnknownAction: 'LLM_REPAIR_THEN_FAIL',
  semanticRecoveryActionDomainMismatch: 'DENY_AND_LLM_REPLAN',
  semanticRecoveryAdvancedNoEvidence: 'RETURN_NO_EVIDENCE',
  generationLlmProvider: '',
  generationModel: '',
  generationTemperature: '',
  generationMaxTokens: '',
  generationTimeout: '',
  openaiValidateOnStartup: false,
  openaiBaseUrl: '',
  openaiModel: 'gpt-4o-mini',
  openaiEmbeddingModel: 'text-embedding-3-small',
  openaiEmbeddingDimensions: '1536',
  openaiMaxTokens: '',
  openaiTemperature: '',
  openaiTimeout: '',
  openaiPriority: '',
  anthropicBaseUrl: '',
  anthropicModel: 'claude-3-haiku-20240307',
  anthropicMaxTokens: '',
  anthropicTemperature: '',
  anthropicTimeout: '',
  anthropicPriority: '',
  azureValidateOnStartup: false,
  azureEndpoint: '',
  azureDeploymentName: '',
  azureEmbeddingDeploymentName: '',
  azureApiVersion: '2024-02-15-preview',
  azureTimeout: '',
  azurePriority: '',
  cohereValidateOnStartup: false,
  cohereBaseUrl: '',
  cohereModel: 'command-r7b-12-2024',
  cohereEmbeddingModel: 'embed-english-v3.0',
  cohereMaxTokens: '',
  cohereTemperature: '',
  cohereTimeout: '',
  coherePriority: '',
  geminiValidateOnStartup: false,
  geminiBaseUrl: '',
  geminiModel: 'gemini-1.5-flash',
  geminiEmbeddingModel: 'gemini-embedding-2',
  geminiMaxTokens: '',
  geminiTemperature: '',
  geminiTimeout: '',
  geminiPriority: '',
  onnxModelAlias: 'all-MiniLM-L6-v2',
  onnxModelPath: '',
  onnxTokenizerPath: '',
  onnxMaxSequenceLength: '512',
  onnxUseGpu: false,
  qdrantHost: '',
  qdrantPort: '6333',
  qdrantGrpcPort: '6334',
  qdrantTimeout: '',
  qdrantPreferGrpc: false,
  qdrantCollectionPrefix: '',
  qdrantManagedCollectionsEnabled: false,
  qdrantCloudAccountId: '',
  qdrantCloudProviderId: 'aws',
  qdrantCloudRegionId: '',
  qdrantCloudPackageId: '',
  qdrantCloudClusterNameOverride: '',
  pineconeEnvironment: '',
  pineconeIndexName: '',
  pineconeProjectId: '',
  pineconeApiHost: '',
  pineconeDimensions: '1536',
  pineconeNamespacePrefix: '',
  pineconeManagedIndexEnabled: false,
  pineconeCloud: 'aws',
  pineconeRegion: 'us-east-1',
  pineconeMetric: 'cosine',
  pineconeDeletionProtectionEnabled: false,
  weaviateScheme: 'https',
  weaviateHost: '',
  weaviatePort: '443',
  weaviateTimeout: '',
  weaviateConsistencyLevelStrong: false,
  weaviateClassPrefix: '',
  weaviateTenantName: '',
  weaviateNativeMultiTenancyEnabled: false,
  milvusHost: '',
  milvusPort: '19530',
  milvusDatabaseName: 'default',
  milvusTimeout: '',
  milvusSecure: false,
  milvusFlushOnWrite: false,
  milvusCollectionPrefix: '',
  zillizCloudProjectId: '',
  zillizCloudRegionId: '',
  zillizCloudClusterPlan: 'Serverless',
  zillizCloudCuType: '',
  zillizCloudCuSize: '',
  zillizCloudClusterNameOverride: '',
}

const providerFormKeys: Array<keyof ProviderFormState> = [
  'knowledgeRetrieval',
  ...retrievalFormKeys,
  'llmProvider',
  'embeddingProvider',
  'vectorStrategy',
  'vectorProvisioningMode',
  'vectorStoragePosture',
  'runtimeProfile',
  'connectorProfile',
  'connectorPlacement',
  'enableFallback',
  'orchestrationLlmProvider',
  'orchestrationModel',
  'orchestrationTemperature',
  'orchestrationMaxTokens',
  'orchestrationTimeout',
  'decisionRecoveryMaxRepairRounds',
  'decisionRecoveryRepairAdmissionTimeoutMs',
  'semanticRecoveryExtractionFailure',
  'semanticRecoveryMissingTarget',
  'semanticRecoveryMissingVectorSpace',
  'semanticRecoveryInvalidVectorSpace',
  'semanticRecoveryUnknownAction',
  'semanticRecoveryActionDomainMismatch',
  'semanticRecoveryAdvancedNoEvidence',
  'generationLlmProvider',
  'generationModel',
  'generationTemperature',
  'generationMaxTokens',
  'generationTimeout',
  'openaiValidateOnStartup',
  'openaiBaseUrl',
  'openaiModel',
  'openaiEmbeddingModel',
  'openaiEmbeddingDimensions',
  'openaiMaxTokens',
  'openaiTemperature',
  'openaiTimeout',
  'openaiPriority',
  'anthropicBaseUrl',
  'anthropicModel',
  'anthropicMaxTokens',
  'anthropicTemperature',
  'anthropicTimeout',
  'anthropicPriority',
  'azureValidateOnStartup',
  'azureEndpoint',
  'azureDeploymentName',
  'azureEmbeddingDeploymentName',
  'azureApiVersion',
  'azureTimeout',
  'azurePriority',
  'cohereValidateOnStartup',
  'cohereBaseUrl',
  'cohereModel',
  'cohereEmbeddingModel',
  'cohereMaxTokens',
  'cohereTemperature',
  'cohereTimeout',
  'coherePriority',
  'geminiValidateOnStartup',
  'geminiBaseUrl',
  'geminiModel',
  'geminiEmbeddingModel',
  'geminiMaxTokens',
  'geminiTemperature',
  'geminiTimeout',
  'geminiPriority',
  'onnxModelAlias',
  'onnxModelPath',
  'onnxTokenizerPath',
  'onnxMaxSequenceLength',
  'onnxUseGpu',
  'qdrantHost',
  'qdrantPort',
  'qdrantGrpcPort',
  'qdrantTimeout',
  'qdrantPreferGrpc',
  'qdrantCollectionPrefix',
  'qdrantManagedCollectionsEnabled',
  'qdrantCloudAccountId',
  'qdrantCloudProviderId',
  'qdrantCloudRegionId',
  'qdrantCloudPackageId',
  'qdrantCloudClusterNameOverride',
  'pineconeEnvironment',
  'pineconeIndexName',
  'pineconeProjectId',
  'pineconeApiHost',
  'pineconeDimensions',
  'pineconeNamespacePrefix',
  'pineconeManagedIndexEnabled',
  'pineconeCloud',
  'pineconeRegion',
  'pineconeMetric',
  'pineconeDeletionProtectionEnabled',
  'weaviateScheme',
  'weaviateHost',
  'weaviatePort',
  'weaviateTimeout',
  'weaviateConsistencyLevelStrong',
  'weaviateClassPrefix',
  'weaviateTenantName',
  'weaviateNativeMultiTenancyEnabled',
  'milvusHost',
  'milvusPort',
  'milvusDatabaseName',
  'milvusTimeout',
  'milvusSecure',
  'milvusFlushOnWrite',
  'milvusCollectionPrefix',
  'zillizCloudProjectId',
  'zillizCloudRegionId',
  'zillizCloudClusterPlan',
  'zillizCloudCuType',
  'zillizCloudCuSize',
  'zillizCloudClusterNameOverride',
]

type SemanticRecoveryFormKey =
  | 'semanticRecoveryExtractionFailure'
  | 'semanticRecoveryMissingTarget'
  | 'semanticRecoveryMissingVectorSpace'
  | 'semanticRecoveryInvalidVectorSpace'
  | 'semanticRecoveryUnknownAction'
  | 'semanticRecoveryActionDomainMismatch'
  | 'semanticRecoveryAdvancedNoEvidence'

const SEMANTIC_RECOVERY_FORM_KEYS = new Set<keyof ProviderFormState>([
  'semanticRecoveryExtractionFailure',
  'semanticRecoveryMissingTarget',
  'semanticRecoveryMissingVectorSpace',
  'semanticRecoveryInvalidVectorSpace',
  'semanticRecoveryUnknownAction',
  'semanticRecoveryActionDomainMismatch',
  'semanticRecoveryAdvancedNoEvidence',
])

const SEMANTIC_RECOVERY_FIELDS: Array<{
  key: SemanticRecoveryFormKey
  label: string
  helperText: string
  options: Array<{ value: string; label: string }>
}> = [
  {
    key: 'semanticRecoveryExtractionFailure',
    label: 'Invalid or incomplete extraction',
    helperText: 'Internal intent attributes are repaired before a final answer using available context and chat history.',
    options: [
      { value: 'LLM_REPAIR_THEN_CONTEXT_ANSWER', label: 'Repair, then answer from context' },
    ],
  },
  {
    key: 'semanticRecoveryMissingTarget',
    label: 'Missing conversational target',
    helperText: 'The runtime must ask the model to repair, then clarify rather than infer a target from wording.',
    options: [
      { value: 'LLM_REPAIR_THEN_CLARIFY', label: 'Repair, then clarify' },
    ],
  },
  {
    key: 'semanticRecoveryMissingVectorSpace',
    label: 'Missing knowledge-source decision',
    helperText: 'Keep source selection internal. Optional fan-out searches only approved sources within their limits.',
    options: [
      { value: 'LLM_REPAIR_THEN_CONTEXT_ANSWER', label: 'Repair, then answer from context' },
      { value: 'BOUNDED_ALLOWED_FAN_OUT', label: 'Bounded allowed-source fan-out' },
    ],
  },
  {
    key: 'semanticRecoveryInvalidVectorSpace',
    label: 'Invalid knowledge-source decision',
    helperText: 'Unknown or disallowed source identifiers are never replaced from query text.',
    options: [
      { value: 'LLM_REPAIR_THEN_CONTEXT_ANSWER', label: 'Repair, then answer from context' },
    ],
  },
  {
    key: 'semanticRecoveryUnknownAction',
    label: 'Unknown or unavailable action',
    helperText: 'Replanning to information is available only when this server-owned policy explicitly permits it.',
    options: [
      { value: 'LLM_REPAIR_THEN_FAIL', label: 'Repair, then fail' },
      { value: 'LLM_REPLAN_TO_INFORMATION', label: 'Model replan to information' },
    ],
  },
  {
    key: 'semanticRecoveryActionDomainMismatch',
    label: 'Action and evidence-domain mismatch',
    helperText: 'The mismatched action is always denied. This controls only the bounded next step.',
    options: [
      { value: 'DENY_AND_FAIL', label: 'Deny and fail' },
      { value: 'DENY_AND_LLM_REPLAN', label: 'Deny and model replan' },
      { value: 'DENY_AND_ALLOWED_RAG', label: 'Deny and allowed retrieval' },
    ],
  },
  {
    key: 'semanticRecoveryAdvancedNoEvidence',
    label: 'Advanced retrieval with no evidence',
    helperText: `Strict mode returns no evidence. Recovery remains bounded by the ${deploymentTerm.lowercase} source allowlist.`,
    options: [
      { value: 'RETURN_NO_EVIDENCE', label: 'Return no evidence' },
      { value: 'BOUNDED_ALLOWED_SPACE_RECOVERY', label: 'Bounded allowed-source recovery' },
    ],
  },
]

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function cloneJson<T>(value: T): T {
  return JSON.parse(JSON.stringify(value ?? null)) as T
}

function readString(config: Record<string, unknown>, key: string, fallback = ''): string {
  const value = config[key]
  if (typeof value === 'string') {
    return value
  }
  if (typeof value === 'number') {
    return String(value)
  }
  return fallback
}

function readBoolean(config: Record<string, unknown>, key: string, fallback = false): boolean {
  const value = config[key]
  if (typeof value === 'boolean') {
    return value
  }
  if (typeof value === 'string') {
    return value.trim().toLowerCase() === 'true'
  }
  return fallback
}

function selectedLlmProviders(form: ProviderFormState): string[] {
  return Array.from(new Set([
    form.llmProvider.trim(),
    form.orchestrationLlmProvider.trim(),
    form.generationLlmProvider.trim(),
  ].filter(Boolean)))
}

function vectorProvisioningLabel(value: string): string {
  switch (value) {
    case 'LOCAL_MANAGED':
      return 'Local runtime-managed'
    case 'EXTERNAL_EXISTING':
      return 'Bring your own'
    case 'PLATFORM_MANAGED':
      return 'Platform-managed'
    default:
      return value
  }
}

function vectorStoragePostureLabel(value: string): string {
  switch (value) {
    case 'EMBEDDED':
      return 'Embedded'
    case 'DEDICATED':
      return 'Dedicated'
    case 'SHARED':
      return 'Shared'
    default:
      return value
  }
}

function supportsLocalManagedVector(strategy: string): boolean {
  return strategy === 'lucene' || strategy === 'memory'
}

function supportsExternalExistingVector(strategy: string): boolean {
  return strategy === 'pinecone' || strategy === 'qdrant' || strategy === 'weaviate' || strategy === 'milvus'
}

function supportsPlatformManagedVector(strategy: string): boolean {
  return strategy === 'pinecone' || strategy === 'qdrant' || strategy === 'milvus'
}

function supportsSharedVectorStorage(strategy: string, provisioningMode: string): boolean {
  return provisioningMode === 'EXTERNAL_EXISTING'
    && ['pinecone', 'qdrant', 'weaviate', 'milvus'].includes(strategy)
}

function defaultVectorStoragePosture(strategy: string, provisioningMode: string): string {
  if (supportsLocalManagedVector(strategy)) {
    return 'EMBEDDED'
  }
  if (supportsExternalExistingVector(strategy) || supportsPlatformManagedVector(strategy)) {
    return 'DEDICATED'
  }
  return provisioningMode === 'LOCAL_MANAGED' ? 'EMBEDDED' : 'DEDICATED'
}

function normalizeVectorStoragePosture(strategy: string, provisioningMode: string, posture: string): string {
  const normalized = posture.trim().toUpperCase()
  if (supportsLocalManagedVector(strategy)) {
    return 'EMBEDDED'
  }
  if (!supportsExternalExistingVector(strategy) && !supportsPlatformManagedVector(strategy)) {
    return defaultVectorStoragePosture(strategy, provisioningMode)
  }
  if (normalized === 'SHARED') {
    return supportsSharedVectorStorage(strategy, provisioningMode) ? 'SHARED' : 'DEDICATED'
  }
  if (normalized === 'EMBEDDED') {
    return defaultVectorStoragePosture(strategy, provisioningMode)
  }
  if (normalized === 'DEDICATED') {
    return 'DEDICATED'
  }
  return defaultVectorStoragePosture(strategy, provisioningMode)
}

function vectorStoragePostureOptions(strategy: string, provisioningMode: string): Array<{ value: string; label: string; helper: string }> {
  if (supportsLocalManagedVector(strategy)) {
    return [
      {
        value: 'EMBEDDED',
        label: 'Embedded',
        helper: `Runtime-local vector stores keep data inside the ${deploymentTerm.lowercase} and do not support shared tenant infrastructure.`,
      },
    ]
  }
  const options = [
    {
      value: 'DEDICATED',
      label: 'Dedicated',
      helper: `This ${deploymentTerm.lowercase} gets its own provider-level vector boundary and does not share tenant data paths with other tenants.`,
    },
  ]
  if (supportsSharedVectorStorage(strategy, provisioningMode)) {
    options.push({
      value: 'SHARED',
      label: 'Shared',
      helper: 'Use provider-native tenant isolation inside a customer-owned shared vector backend. Shared mode is only available for external existing backends that support strong isolation.',
    })
  }
  return options
}

function vectorStoragePostureGuidance(strategy: string, provisioningMode: string, posture: string): string {
  const selected = vectorStoragePostureOptions(strategy, provisioningMode).find((option) => option.value === posture)
  return selected?.helper ?? `Choose whether this ${deploymentTerm.lowercase} uses embedded, dedicated, or provider-native shared vector storage.`
}

function hyphenScopeToken(raw: string | null | undefined, fallback: string): string {
  let normalized = (raw ?? '').trim().toLowerCase()
  normalized = normalized.replace(/[^a-z0-9]+/g, '-').replace(/^-+/, '').replace(/-+$/, '')
  if (!normalized) {
    normalized = fallback
  }
  if (/^\d/.test(normalized)) {
    normalized = `${fallback}-${normalized}`
  }
  return normalized
}

function underscoreScopeToken(raw: string | null | undefined, fallback: string): string {
  let normalized = (raw ?? '').trim().toLowerCase()
  normalized = normalized.replace(/[^a-z0-9]+/g, '_').replace(/^_+/, '').replace(/_+$/, '').replace(/_+/g, '_')
  if (!normalized) {
    normalized = fallback
  }
  if (/^\d/.test(normalized)) {
    normalized = `${fallback}_${normalized}`
  }
  return normalized
}

function vectorProvisioningOptions(strategy: string): Array<{ value: string; label: string; helper: string }> {
  if (supportsLocalManagedVector(strategy)) {
    return [
      {
        value: 'LOCAL_MANAGED',
        label: 'Local runtime-managed',
        helper: 'This backend is local to the runtime process, so no external vendor infrastructure is provisioned.',
      },
    ]
  }
  if (strategy === 'pinecone') {
    return [
      {
        value: 'PLATFORM_MANAGED',
        label: 'Platform-managed',
        helper: `The platform creates or reconciles the Pinecone index and binds the resulting host back into the ${deploymentTerm.lowercase}.`,
      },
      {
        value: 'EXTERNAL_EXISTING',
        label: 'Bring your own',
        helper: 'Use an existing Pinecone target and keep provider-side ownership outside the platform.',
      },
    ]
  }
  if (strategy === 'qdrant') {
    return [
      {
        value: 'PLATFORM_MANAGED',
        label: 'Platform-managed',
        helper: `The platform creates or reuses a Qdrant Cloud cluster, issues a ${deploymentTerm.lowercase}-scoped database key, and reconciles one collection per entity type.`,
      },
      {
        value: 'EXTERNAL_EXISTING',
        label: 'Bring your own',
        helper: 'Use an existing Qdrant endpoint and keep provider-side ownership outside the platform.',
      },
    ]
  }
  if (strategy === 'milvus') {
    return [
      {
        value: 'PLATFORM_MANAGED',
        label: 'Platform-managed',
        helper: `The platform creates or reuses a Zilliz Cloud cluster, stores ${deploymentTerm.lowercase}-scoped runtime credentials, and binds the resolved Milvus endpoint back into runtime config.`,
      },
      {
        value: 'EXTERNAL_EXISTING',
        label: 'Bring your own',
        helper: 'Use an existing Milvus or Zilliz endpoint and keep provider-side ownership outside the platform.',
      },
    ]
  }
  if (strategy === 'weaviate') {
    return [
      {
        value: 'EXTERNAL_EXISTING',
        label: 'Bring your own',
        helper: 'Use an existing Weaviate Cloud or operator-managed Weaviate cluster and keep provider-side ownership outside the platform.',
      },
    ]
  }
  return []
}

function defaultVectorProvisioningMode(strategy: string, platformManagedDefault = false): string {
  if (supportsLocalManagedVector(strategy)) {
    return 'LOCAL_MANAGED'
  }
  if (strategy === 'pinecone' || strategy === 'qdrant' || strategy === 'milvus') {
    return platformManagedDefault ? 'PLATFORM_MANAGED' : 'EXTERNAL_EXISTING'
  }
  if (supportsExternalExistingVector(strategy)) {
    return 'EXTERNAL_EXISTING'
  }
  return 'LOCAL_MANAGED'
}

function normalizeVectorProvisioningMode(strategy: string, mode: string, platformManagedDefault = false): string {
  const normalized = mode.trim().toUpperCase()
  const supported = vectorProvisioningOptions(strategy).map((option) => option.value)
  return supported.includes(normalized)
    ? normalized
    : defaultVectorProvisioningMode(strategy, platformManagedDefault)
}

function provisioningModeGuidance(strategy: string, mode: string): string {
  const selected = vectorProvisioningOptions(strategy).find((option) => option.value === mode)
  return selected?.helper ?? 'Choose how the selected vector backend should be owned and provisioned.'
}

function provisioningCapabilityMessage(strategy: string): { severity: 'info' | 'warning' | 'success'; message: string } {
  switch (strategy) {
    case 'pinecone':
      return {
        severity: 'success',
        message: 'Pinecone currently supports both bring-your-own and platform-managed provisioning. The platform can create or reconcile the serverless index when platform-managed mode is selected.',
      }
    case 'qdrant':
      return {
        severity: 'success',
        message: `Qdrant now supports both bring-your-own and platform-managed provisioning. The platform can create or reuse a Qdrant Cloud cluster and issue a ${deploymentTerm.lowercase}-scoped database key automatically.`,
      }
    case 'weaviate':
      return {
        severity: 'info',
        message: 'Weaviate Cloud is supported as an external managed service target. The platform verifies connectivity and binds runtime config, but Weaviate cluster lifecycle still stays in the vendor console.',
      }
    case 'milvus':
      return {
        severity: 'success',
        message: `Milvus now supports both bring-your-own and platform-managed provisioning. The platform can provision or reuse a Zilliz Cloud cluster, bind ${deploymentTerm.lowercase}-scoped runtime credentials, and wire the resolved endpoint back into runtime config.`,
      }
    default:
      return {
        severity: 'info',
        message: 'This vector backend is runtime-local, so the platform does not provision an external vector service.',
      }
  }
}

function syncProvisioningMode(form: ProviderFormState, nextMode: string): ProviderFormState {
  const normalizedMode = normalizeVectorProvisioningMode(
    form.vectorStrategy,
    nextMode,
    form.pineconeManagedIndexEnabled,
  )
  const milvusExternalConnection = form.vectorStrategy === 'milvus' && form.vectorProvisioningMode === 'EXTERNAL_EXISTING'
    ? { host: form.milvusHost, port: form.milvusPort, secure: form.milvusSecure, storagePosture: form.vectorStoragePosture }
    : form.milvusExternalConnection
  const restoringMilvus = form.vectorStrategy === 'milvus' && normalizedMode === 'EXTERNAL_EXISTING'
    && form.vectorProvisioningMode !== normalizedMode
  const vectorStoragePosture = normalizeVectorStoragePosture(
    form.vectorStrategy,
    normalizedMode,
    restoringMilvus ? milvusExternalConnection?.storagePosture ?? 'DEDICATED' : form.vectorStoragePosture,
  )
  return {
    ...form,
    vectorProvisioningMode: normalizedMode,
    vectorStoragePosture,
    // Browser-only buffer: a mode toggle must not overwrite the customer's BYO endpoint.
    milvusExternalConnection,
    pineconeManagedIndexEnabled:
      form.vectorStrategy === 'pinecone'
        ? normalizedMode === 'PLATFORM_MANAGED'
        : form.pineconeManagedIndexEnabled,
    qdrantManagedCollectionsEnabled:
      form.vectorStrategy === 'qdrant'
        ? normalizedMode === 'PLATFORM_MANAGED'
          ? true
          : vectorStoragePosture === 'SHARED'
            ? false
            : form.qdrantManagedCollectionsEnabled
        : form.qdrantManagedCollectionsEnabled,
    weaviateNativeMultiTenancyEnabled:
      form.vectorStrategy === 'weaviate'
        ? vectorStoragePosture === 'SHARED' || form.weaviateNativeMultiTenancyEnabled
        : form.weaviateNativeMultiTenancyEnabled,
    milvusHost: restoringMilvus ? milvusExternalConnection?.host ?? '' :
      form.vectorStrategy === 'milvus' && normalizedMode === 'PLATFORM_MANAGED' ? '' : form.milvusHost,
    milvusSecure: restoringMilvus ? milvusExternalConnection?.secure ?? false :
      form.vectorStrategy === 'milvus'
        ? normalizedMode === 'PLATFORM_MANAGED' || form.milvusSecure
        : form.milvusSecure,
    milvusPort: restoringMilvus ? milvusExternalConnection?.port ?? DEFAULT_PROVIDER_FORM_STATE.milvusPort :
      form.vectorStrategy === 'milvus' && normalizedMode === 'PLATFORM_MANAGED'
        ? '443'
        : form.milvusPort,
  }
}

function syncVectorStrategy(form: ProviderFormState, nextStrategy: string): ProviderFormState {
  const nextMode = normalizeVectorProvisioningMode(
    nextStrategy,
    form.vectorProvisioningMode,
    nextStrategy === 'pinecone' ? form.pineconeManagedIndexEnabled : false,
  )
  const vectorStoragePosture = normalizeVectorStoragePosture(
    nextStrategy,
    nextMode,
    form.vectorStoragePosture,
  )
  return {
    ...form,
    vectorStrategy: nextStrategy,
    vectorProvisioningMode: nextMode,
    vectorStoragePosture,
    pineconeManagedIndexEnabled: nextStrategy === 'pinecone' ? nextMode === 'PLATFORM_MANAGED' : false,
    qdrantManagedCollectionsEnabled:
      nextStrategy === 'qdrant'
        ? nextMode === 'PLATFORM_MANAGED'
          ? true
          : vectorStoragePosture === 'SHARED'
            ? false
            : form.qdrantManagedCollectionsEnabled
        : false,
    weaviateNativeMultiTenancyEnabled:
      nextStrategy === 'weaviate'
        ? vectorStoragePosture === 'SHARED' || form.weaviateNativeMultiTenancyEnabled
        : false,
    milvusSecure:
      nextStrategy === 'milvus'
        ? nextMode === 'PLATFORM_MANAGED' || form.milvusSecure
        : form.milvusSecure,
    milvusPort:
      nextStrategy === 'milvus' && nextMode === 'PLATFORM_MANAGED'
        ? '443'
        : form.milvusPort,
  }
}

function syncVectorStoragePosture(form: ProviderFormState, nextPosture: string): ProviderFormState {
  const vectorStoragePosture = normalizeVectorStoragePosture(
    form.vectorStrategy,
    form.vectorProvisioningMode,
    nextPosture,
  )
  return {
    ...form,
    vectorStoragePosture,
    qdrantManagedCollectionsEnabled:
      form.vectorStrategy === 'qdrant'
        ? vectorStoragePosture === 'SHARED'
          ? false
          : form.vectorProvisioningMode === 'PLATFORM_MANAGED' || form.qdrantManagedCollectionsEnabled
        : form.qdrantManagedCollectionsEnabled,
    weaviateNativeMultiTenancyEnabled:
      form.vectorStrategy === 'weaviate'
        ? vectorStoragePosture === 'SHARED' || form.weaviateNativeMultiTenancyEnabled
        : form.weaviateNativeMultiTenancyEnabled,
  }
}

function readEntityTypes(config: unknown): string[] {
  if (!isRecord(config)) {
    return []
  }
  const entities = isRecord(config['ai-entities']) ? config['ai-entities'] : null
  if (!entities) {
    return []
  }
  return Object.keys(entities)
    .map((value) => value.trim())
    .filter(Boolean)
}

function buildManagedVectorDraftSummary(form: ProviderFormState, entityTypes: string[]): ManagedVectorDraftSummary {
  if (form.vectorStrategy === 'pinecone' && form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
    return {
      enabled: true,
      mode: 'MANAGED_SERVERLESS_INDEX',
      targets: [
        `${form.pineconeIndexName.trim() || 'Index name not configured'} (${form.pineconeCloud.trim() || 'aws'}/${form.pineconeRegion.trim() || 'region not configured'})`,
      ],
      message: form.pineconeIndexName.trim()
        ? 'Apply will create or reconcile the Pinecone serverless index, resolve its API host, and bind runtime to the managed resource.'
        : 'Platform-managed Pinecone serverless provisioning is enabled, but pineconeIndexName still needs review before apply.',
    }
  }
  if (form.vectorStrategy === 'qdrant' && form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
    return {
      enabled: true,
      mode: 'MANAGED_CLOUD_CLUSTER',
      targets: [
        `${form.qdrantCloudClusterNameOverride.trim() || `${deploymentTerm.lowercase}-managed cluster`} (${form.qdrantCloudProviderId.trim() || 'aws'}/${form.qdrantCloudRegionId.trim() || 'region not configured'})`,
        ...(entityTypes.length > 0 ? entityTypes : ['No entity types configured']),
      ],
      message: form.qdrantCloudRegionId.trim()
        ? `Apply will create or reuse a Qdrant Cloud cluster, issue a ${deploymentTerm.lowercase}-scoped database key, and reconcile one collection per configured entity type.`
        : 'Platform-managed Qdrant Cloud provisioning is enabled, but qdrantCloudRegionId still needs review before apply.',
    }
  }
  if (form.vectorStrategy === 'milvus' && form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
    return {
      enabled: true,
      mode: 'MANAGED_ZILLIZ_CLOUD_CLUSTER',
      targets: [
        `${form.zillizCloudClusterNameOverride.trim() || `${deploymentTerm.lowercase}-managed cluster`} (${form.zillizCloudProjectId.trim() || 'project not configured'} / ${form.zillizCloudRegionId.trim() || 'region not configured'} / ${form.zillizCloudClusterPlan.trim() || 'Serverless'})`,
      ],
      message: form.zillizCloudProjectId.trim() && form.zillizCloudRegionId.trim()
        ? `Apply will create or reconcile a Zilliz Cloud managed Milvus cluster, store ${deploymentTerm.lowercase}-scoped runtime credentials, and bind the resolved endpoint back into runtime config.`
        : 'Platform-managed Zilliz Cloud provisioning is enabled, but zillizCloudProjectId and zillizCloudRegionId still need review before apply.',
    }
  }
  if (form.vectorStrategy === 'qdrant' && form.qdrantManagedCollectionsEnabled) {
    return {
      enabled: true,
      mode: 'MANAGED_COLLECTIONS',
      targets: entityTypes.length > 0 ? entityTypes : ['No entity types configured'],
      message: entityTypes.length > 0
        ? `Apply will create or reconcile Qdrant collections for the configured entity types${form.qdrantHost.trim() ? ` on ${form.qdrantHost.trim()}` : ''}.`
        : 'Platform-managed Qdrant collections are enabled, but entity types still need review before apply.',
    }
  }
  return {
    enabled: false,
    mode: 'NONE',
    targets: [],
    message: 'Platform-managed external vector provisioning is not enabled for this draft.',
  }
}

function buildSharedVectorHandlePreview(
  form: ProviderFormState,
  selectedDeploymentSummary: Pick<DeploymentSummary, 'binding'> | null,
): SharedVectorHandlePreview | null {
  const binding = selectedDeploymentSummary?.binding
  if (!binding) {
    return {
      severity: 'warning',
      title: 'Tenant binding required for shared storage',
      lines: [
        `Shared vector storage depends on the ${deploymentTerm.lowercase} being bound to a customer and tenant.`,
        `Bind this ${deploymentTerm.lowercase} to a tenant before relying on shared provider-native handles.`,
      ],
    }
  }

  if (form.vectorStoragePosture !== 'SHARED') {
    return null
  }

  const customerToken = hyphenScopeToken(binding.customerId, 'customer')
  const tenantToken = hyphenScopeToken(binding.tenantId, 'tenant')
  const customerTokenUnderscore = underscoreScopeToken(binding.customerId, 'customer')
  const tenantTokenUnderscore = underscoreScopeToken(binding.tenantId, 'tenant')
  const lines = [
    `Customer: ${binding.customerName || binding.customerId || 'Unbound customer'}`,
    `Tenant: ${binding.tenantName || binding.tenantId || 'Unbound tenant'}`,
    `Storage posture: ${vectorStoragePostureLabel(form.vectorStoragePosture)}`,
  ]

  if (form.vectorStrategy === 'pinecone') {
    const namespacePrefix = form.pineconeNamespacePrefix.trim() || `${customerToken}--${tenantToken}`
    lines.push(`Pinecone index: ${form.pineconeIndexName.trim() || 'runtime-configured index'}`)
    lines.push(`Resolved namespace prefix: ${namespacePrefix}`)
    lines.push(`Example namespace: ${namespacePrefix}__product`)
  }

  if (form.vectorStrategy === 'qdrant') {
    const collectionPrefix = form.qdrantCollectionPrefix.trim() || `${customerTokenUnderscore}__${tenantTokenUnderscore}__`
    lines.push(`Resolved collection prefix: ${collectionPrefix}`)
    lines.push(`Example collection: ${collectionPrefix}product`)
  }

  if (form.vectorStrategy === 'weaviate') {
    const classPrefix = form.weaviateClassPrefix.trim() || `${customerTokenUnderscore}_`
    const tenantName = form.weaviateTenantName.trim() || tenantToken
    lines.push(`Configured class prefix seed: ${classPrefix}`)
    lines.push(`Resolved tenant name: ${tenantName}`)
    lines.push(`Native multi-tenancy enabled: ${String(form.weaviateNativeMultiTenancyEnabled)}`)
    lines.push('Effective Weaviate class names are normalized by the platform/runtime and shown in tenant-scope diagnostics after save or apply.')
  }

  if (form.vectorStrategy === 'milvus') {
    const collectionPrefix = form.milvusCollectionPrefix.trim() || `${customerTokenUnderscore}__${tenantTokenUnderscore}__`
    lines.push(`Milvus database: ${form.milvusDatabaseName.trim() || 'default'}`)
    lines.push(`Resolved collection prefix: ${collectionPrefix}`)
    lines.push(`Example collection: ${collectionPrefix}product`)
  }

  return {
    severity: 'info',
    title: 'Tenant-scoped provider handle preview',
    lines,
  }
}

function buildVendorSetupGuides(
  form: ProviderFormState,
  entityTypes: string[],
  providerSecrets: DeploymentSecretUsageItemSummary[],
): VendorSetupGuide[] {
  const findSecret = (secretName: string) => providerSecrets.find((secret) => secret.secretName === secretName)
  const guides: VendorSetupGuide[] = []

  if (form.vectorStrategy === 'qdrant') {
    const qdrantApiKey = findSecret('QDRANT_API_KEY')
    const qdrantCloudManagementKey = findSecret('QDRANT_CLOUD_MANAGEMENT_API_KEY')
    const host = form.qdrantHost.trim()
    const usingFullUrl = /^https?:\/\//i.test(host)
    guides.push({
      key: 'qdrant',
      severity: form.vectorProvisioningMode === 'PLATFORM_MANAGED'
        ? (!form.qdrantCloudRegionId.trim() || !qdrantCloudManagementKey?.present || entityTypes.length === 0 ? 'warning' : 'info')
        : (!host || (form.qdrantManagedCollectionsEnabled && entityTypes.length === 0) ? 'warning' : 'info'),
      title: form.vectorProvisioningMode === 'PLATFORM_MANAGED' ? 'Qdrant Cloud managed onboarding' : 'Qdrant cluster onboarding',
      lines: form.vectorProvisioningMode === 'PLATFORM_MANAGED'
        ? [
            `Provisioning mode: ${vectorProvisioningLabel(form.vectorProvisioningMode)}`,
            `Qdrant Cloud target: ${form.qdrantCloudProviderId.trim() || 'aws'}/${form.qdrantCloudRegionId.trim() || 'region not configured'}`,
            form.qdrantCloudAccountId.trim()
              ? `Pinned Qdrant Cloud account: ${form.qdrantCloudAccountId.trim()}`
              : 'Account will auto-resolve from the management key when only one Qdrant Cloud account is accessible.',
            form.qdrantCloudPackageId.trim()
              ? `Pinned Qdrant Cloud package: ${form.qdrantCloudPackageId.trim()}`
              : 'Package selection will auto-pick the cheapest active package in the chosen region.',
            qdrantCloudManagementKey?.present
              ? `${qdrantCloudManagementKey.displayName} is available from ${qdrantCloudManagementKey.source.toLowerCase()}.`
              : 'QDRANT_CLOUD_MANAGEMENT_API_KEY is not configured. Add it in Secrets before applying a platform-managed Qdrant cluster.',
            entityTypes.length > 0
              ? `Apply will create or reconcile one Qdrant collection per entity type: ${entityTypes.join(', ')}.`
              : 'Platform-managed Qdrant Cloud provisioning requires at least one configured entity type in Entities.',
          ]
        : [
            `Provisioning mode: ${vectorProvisioningLabel(form.vectorProvisioningMode)}`,
            host
              ? usingFullUrl
                ? `Qdrant target: ${host}. Port fields are ignored when a full URL is supplied.`
                : `Qdrant target: ${host}:${form.qdrantPort.trim() || '6333'} with gRPC ${form.qdrantGrpcPort.trim() || '6334'}.`
              : 'Set qdrantHost to a hostname or full https:// cluster endpoint. For Qdrant Cloud, paste the full cluster URL.',
            qdrantApiKey?.present
              ? `${qdrantApiKey.displayName} is available from ${qdrantApiKey.source.toLowerCase()}.`
              : 'QDRANT_API_KEY is not configured. Add it in Secrets if the target cluster requires authentication.',
            form.qdrantManagedCollectionsEnabled
              ? entityTypes.length > 0
                ? `Apply will create or reconcile one Qdrant collection per entity type: ${entityTypes.join(', ')}.`
                : 'Managed collections are enabled, but no entity types are configured yet in Entities.'
              : 'Managed collection reconciliation is disabled. The platform will use existing Qdrant collections only.',
          ],
    })
  }

  if (form.vectorStrategy === 'pinecone') {
    const pineconeApiKey = findSecret('PINECONE_API_KEY')
    guides.push({
      key: 'pinecone',
      severity: form.vectorProvisioningMode === 'PLATFORM_MANAGED'
        && (!form.pineconeIndexName.trim() || !form.pineconeRegion.trim() || !pineconeApiKey?.present)
        ? 'warning'
        : 'info',
      title: form.vectorProvisioningMode === 'PLATFORM_MANAGED'
        ? 'Pinecone serverless managed onboarding'
        : 'Pinecone bring-your-own onboarding',
      lines: [
        `Provisioning mode: ${vectorProvisioningLabel(form.vectorProvisioningMode)}`,
        form.vectorProvisioningMode === 'PLATFORM_MANAGED'
          ? `Platform-managed serverless index provisioning is enabled for ${form.pineconeIndexName.trim() || 'the pending index name'}.`
          : 'Bring-your-own mode is active. The runtime expects the Pinecone index and host binding to exist already.',
        `Pinecone cloud/region: ${form.pineconeCloud.trim() || 'aws'}/${form.pineconeRegion.trim() || 'region not configured'}`,
        pineconeApiKey?.present
          ? `${pineconeApiKey.displayName} is available from ${pineconeApiKey.source.toLowerCase()}.`
          : 'PINECONE_API_KEY is not configured. Add it in Secrets before using Pinecone in either platform-managed or bring-your-own mode.',
        form.pineconeApiHost.trim()
          ? `Pinned API host: ${form.pineconeApiHost.trim()}`
          : form.vectorProvisioningMode === 'PLATFORM_MANAGED'
            ? 'Leave API host empty. The platform resolves it from the Pinecone control plane during apply.'
            : 'Leave API host empty unless you want to target a fully qualified Pinecone host explicitly.',
      ],
    })
  }

  if (form.vectorStrategy === 'weaviate') {
    const weaviateApiKey = findSecret('WEAVIATE_API_KEY')
    guides.push({
      key: 'weaviate',
      severity: form.weaviateHost.trim() ? 'info' : 'warning',
      title: 'Weaviate Cloud onboarding',
      lines: [
        `Provisioning mode: ${vectorProvisioningLabel(form.vectorProvisioningMode)}`,
        form.weaviateHost.trim()
          ? `Weaviate target: ${form.weaviateScheme.trim() || 'https'}://${form.weaviateHost.trim()}:${form.weaviatePort.trim() || '443'}`
          : 'Set the Weaviate Cloud cluster host before publish/apply.',
        weaviateApiKey?.present
          ? `${weaviateApiKey.displayName} is available from ${weaviateApiKey.source.toLowerCase()}.`
          : 'WEAVIATE_API_KEY is not configured. Add it in Secrets if the cluster is protected.',
        'Weaviate Cloud cluster lifecycle remains vendor-managed today. Create, resize, and rotate cluster-level access in the Weaviate console, then bind the resulting endpoint here.',
      ],
    })
  }

  if (form.vectorStrategy === 'milvus') {
    const milvusUsername = findSecret('MILVUS_USERNAME')
    const milvusPassword = findSecret('MILVUS_PASSWORD')
    const zillizApiKey = findSecret('ZILLIZ_CLOUD_API_KEY')
    guides.push({
      key: 'milvus',
      severity: form.vectorProvisioningMode === 'PLATFORM_MANAGED'
        ? (!form.zillizCloudProjectId.trim() || !form.zillizCloudRegionId.trim() || !zillizApiKey?.present ? 'warning' : 'info')
        : (form.milvusHost.trim() ? 'info' : 'warning'),
      title: form.vectorProvisioningMode === 'PLATFORM_MANAGED'
        ? 'Zilliz Cloud managed onboarding'
        : 'Milvus cluster onboarding',
      lines: form.vectorProvisioningMode === 'PLATFORM_MANAGED'
        ? [
            `Provisioning mode: ${vectorProvisioningLabel(form.vectorProvisioningMode)}`,
            `Zilliz Cloud target: ${form.zillizCloudProjectId.trim() || 'project not configured'} / ${form.zillizCloudRegionId.trim() || 'region not configured'} / ${form.zillizCloudClusterPlan.trim() || 'Serverless'}`,
            form.zillizCloudClusterNameOverride.trim()
              ? `Cluster name override: ${form.zillizCloudClusterNameOverride.trim()}`
              : `Cluster name will be derived from the ${deploymentTerm.lowercase} id unless you override it.`,
            zillizApiKey?.present
              ? `${zillizApiKey.displayName} is available from ${zillizApiKey.source.toLowerCase()}.`
              : 'ZILLIZ_CLOUD_API_KEY is not configured. Add it in Secrets before applying a platform-managed Zilliz Cloud cluster.',
            ['Standard', 'Enterprise'].includes(form.zillizCloudClusterPlan.trim())
              ? `Dedicated plan settings: ${form.zillizCloudCuType.trim() || 'CU type not configured'} / ${form.zillizCloudCuSize.trim() || 'CU size not configured'} CU`
              : 'Free and Serverless plans do not require dedicated CU settings.',
            `Apply will create or reuse the Zilliz Cloud cluster, store ${deploymentTerm.lowercase}-scoped Milvus runtime credentials, and wire the resolved endpoint back into runtime config automatically.`,
          ]
        : [
            `Provisioning mode: ${vectorProvisioningLabel(form.vectorProvisioningMode)}`,
            form.milvusHost.trim()
              ? `Milvus target: ${form.milvusSecure ? 'tls' : 'tcp'}://${form.milvusHost.trim()}:${form.milvusPort.trim() || '19530'}`
              : 'Set the Milvus host before publish/apply.',
            milvusUsername?.present && milvusPassword?.present
              ? 'Milvus username and password are both available from the platform secret workspace.'
              : 'MILVUS_USERNAME and MILVUS_PASSWORD are optional. Add them in Secrets when the Milvus service requires authentication.',
          ],
    })
  }

  return guides
}

function readProviderForm(config: unknown): ProviderFormState {
  const record = isRecord(config) ? config : {}
  const decisionRecovery = isRecord(record.decisionRecovery) ? record.decisionRecovery : {}
  const orchestrationModeOverrides = isRecord(record.orchestrationModeOverrides)
    ? record.orchestrationModeOverrides
    : {}
  const executorOverrides = isRecord(orchestrationModeOverrides.executor)
    ? orchestrationModeOverrides.executor
    : {}
  const semanticRecovery = isRecord(executorOverrides.semanticRecovery)
    ? executorOverrides.semanticRecovery
    : {}
  const vectorStrategy = readString(record, 'vectorStrategy', DEFAULT_PROVIDER_FORM_STATE.vectorStrategy)
  const vectorProvisioningMode = normalizeVectorProvisioningMode(
    vectorStrategy,
    readString(record, 'vectorProvisioningMode'),
    readBoolean(record, 'pineconeManagedIndexEnabled') || readString(record, 'vectorProvisioningMode').trim().toUpperCase() === 'PLATFORM_MANAGED',
  )
  const vectorStoragePosture = normalizeVectorStoragePosture(
    vectorStrategy,
    vectorProvisioningMode,
    readString(record, 'vectorStoragePosture', DEFAULT_PROVIDER_FORM_STATE.vectorStoragePosture),
  )
  return {
    ...readRetrievalForm(config),
    knowledgeRetrieval: isRecord(config) && config.knowledgeRetrieval != null ? JSON.stringify(config.knowledgeRetrieval) : '',
    llmProvider: readString(record, 'llmProvider', DEFAULT_PROVIDER_FORM_STATE.llmProvider),
    embeddingProvider: readString(record, 'embeddingProvider', DEFAULT_PROVIDER_FORM_STATE.embeddingProvider),
    vectorStrategy,
    vectorProvisioningMode,
    vectorStoragePosture,
    runtimeProfile: readString(record, 'runtimeProfile', DEFAULT_PROVIDER_FORM_STATE.runtimeProfile),
    connectorProfile: readString(record, 'connectorProfile', DEFAULT_PROVIDER_FORM_STATE.connectorProfile),
    connectorPlacement: readString(record, 'connectorPlacement', DEFAULT_PROVIDER_FORM_STATE.connectorPlacement),
    enableFallback: readBoolean(record, 'enableFallback', DEFAULT_PROVIDER_FORM_STATE.enableFallback),
    orchestrationLlmProvider: readString(record, 'orchestrationLlmProvider'),
    orchestrationModel: readString(record, 'orchestrationModel'),
    orchestrationTemperature: readString(record, 'orchestrationTemperature'),
    orchestrationMaxTokens: readString(record, 'orchestrationMaxTokens'),
    orchestrationTimeout: readString(record, 'orchestrationTimeout'),
    decisionRecoveryMaxRepairRounds: readString(decisionRecovery, 'maxRepairRounds', '3'),
    decisionRecoveryRepairAdmissionTimeoutMs: readString(decisionRecovery, 'repairAdmissionTimeoutMs', '30000'),
    semanticRecoveryExtractionFailure: currentContextRecoveryPolicy(readString(
      semanticRecovery,
      'extractionFailure',
      DEFAULT_PROVIDER_FORM_STATE.semanticRecoveryExtractionFailure,
    ).toUpperCase()),
    semanticRecoveryMissingTarget: readString(
      semanticRecovery,
      'missingTarget',
      DEFAULT_PROVIDER_FORM_STATE.semanticRecoveryMissingTarget,
    ).toUpperCase(),
    semanticRecoveryMissingVectorSpace: currentContextRecoveryPolicy(readString(
      semanticRecovery,
      'missingVectorSpace',
      DEFAULT_PROVIDER_FORM_STATE.semanticRecoveryMissingVectorSpace,
    ).toUpperCase()),
    semanticRecoveryInvalidVectorSpace: currentContextRecoveryPolicy(readString(
      semanticRecovery,
      'invalidVectorSpace',
      DEFAULT_PROVIDER_FORM_STATE.semanticRecoveryInvalidVectorSpace,
    ).toUpperCase()),
    semanticRecoveryUnknownAction: readString(
      semanticRecovery,
      'unknownAction',
      DEFAULT_PROVIDER_FORM_STATE.semanticRecoveryUnknownAction,
    ).toUpperCase(),
    semanticRecoveryActionDomainMismatch: readString(
      semanticRecovery,
      'actionDomainMismatch',
      DEFAULT_PROVIDER_FORM_STATE.semanticRecoveryActionDomainMismatch,
    ).toUpperCase(),
    semanticRecoveryAdvancedNoEvidence: readString(
      semanticRecovery,
      'advancedNoEvidence',
      DEFAULT_PROVIDER_FORM_STATE.semanticRecoveryAdvancedNoEvidence,
    ).toUpperCase(),
    generationLlmProvider: readString(record, 'generationLlmProvider'),
    generationModel: readString(record, 'generationModel'),
    generationTemperature: readString(record, 'generationTemperature'),
    generationMaxTokens: readString(record, 'generationMaxTokens'),
    generationTimeout: readString(record, 'generationTimeout'),
    openaiValidateOnStartup: readBoolean(record, 'openaiValidateOnStartup'),
    openaiBaseUrl: readString(record, 'openaiBaseUrl'),
    openaiModel: readString(record, 'openaiModel', DEFAULT_PROVIDER_FORM_STATE.openaiModel),
    openaiEmbeddingModel: readString(record, 'openaiEmbeddingModel', DEFAULT_PROVIDER_FORM_STATE.openaiEmbeddingModel),
    openaiEmbeddingDimensions: readString(record, 'openaiEmbeddingDimensions', DEFAULT_PROVIDER_FORM_STATE.openaiEmbeddingDimensions),
    openaiMaxTokens: readString(record, 'openaiMaxTokens'),
    openaiTemperature: readString(record, 'openaiTemperature'),
    openaiTimeout: readString(record, 'openaiTimeout'),
    openaiPriority: readString(record, 'openaiPriority'),
    anthropicBaseUrl: readString(record, 'anthropicBaseUrl'),
    anthropicModel: readString(record, 'anthropicModel', DEFAULT_PROVIDER_FORM_STATE.anthropicModel),
    anthropicMaxTokens: readString(record, 'anthropicMaxTokens'),
    anthropicTemperature: readString(record, 'anthropicTemperature'),
    anthropicTimeout: readString(record, 'anthropicTimeout'),
    anthropicPriority: readString(record, 'anthropicPriority'),
    azureValidateOnStartup: readBoolean(record, 'azureValidateOnStartup'),
    azureEndpoint: readString(record, 'azureEndpoint'),
    azureDeploymentName: readString(record, 'azureDeploymentName'),
    azureEmbeddingDeploymentName: readString(record, 'azureEmbeddingDeploymentName'),
    azureApiVersion: readString(record, 'azureApiVersion', DEFAULT_PROVIDER_FORM_STATE.azureApiVersion),
    azureTimeout: readString(record, 'azureTimeout'),
    azurePriority: readString(record, 'azurePriority'),
    cohereValidateOnStartup: readBoolean(record, 'cohereValidateOnStartup'),
    cohereBaseUrl: readString(record, 'cohereBaseUrl'),
    cohereModel: readString(record, 'cohereModel', DEFAULT_PROVIDER_FORM_STATE.cohereModel),
    cohereEmbeddingModel: readString(record, 'cohereEmbeddingModel', DEFAULT_PROVIDER_FORM_STATE.cohereEmbeddingModel),
    cohereMaxTokens: readString(record, 'cohereMaxTokens'),
    cohereTemperature: readString(record, 'cohereTemperature'),
    cohereTimeout: readString(record, 'cohereTimeout'),
    coherePriority: readString(record, 'coherePriority'),
    geminiValidateOnStartup: readBoolean(record, 'geminiValidateOnStartup'),
    geminiBaseUrl: readString(record, 'geminiBaseUrl'),
    geminiModel: readString(record, 'geminiModel', DEFAULT_PROVIDER_FORM_STATE.geminiModel),
    geminiEmbeddingModel: readString(record, 'geminiEmbeddingModel', DEFAULT_PROVIDER_FORM_STATE.geminiEmbeddingModel),
    geminiMaxTokens: readString(record, 'geminiMaxTokens'),
    geminiTemperature: readString(record, 'geminiTemperature'),
    geminiTimeout: readString(record, 'geminiTimeout'),
    geminiPriority: readString(record, 'geminiPriority'),
    onnxModelAlias: readString(record, 'onnxModelAlias', DEFAULT_PROVIDER_FORM_STATE.onnxModelAlias),
    onnxModelPath: readString(record, 'onnxModelPath'),
    onnxTokenizerPath: readString(record, 'onnxTokenizerPath'),
    onnxMaxSequenceLength: readString(record, 'onnxMaxSequenceLength', DEFAULT_PROVIDER_FORM_STATE.onnxMaxSequenceLength),
    onnxUseGpu: readBoolean(record, 'onnxUseGpu'),
    qdrantHost: readString(record, 'qdrantHost'),
    qdrantPort: readString(record, 'qdrantPort', DEFAULT_PROVIDER_FORM_STATE.qdrantPort),
    qdrantGrpcPort: readString(record, 'qdrantGrpcPort', DEFAULT_PROVIDER_FORM_STATE.qdrantGrpcPort),
    qdrantTimeout: readString(record, 'qdrantTimeout'),
    qdrantPreferGrpc: readBoolean(record, 'qdrantPreferGrpc'),
    qdrantCollectionPrefix: readString(record, 'qdrantCollectionPrefix'),
    qdrantManagedCollectionsEnabled:
      vectorStrategy === 'qdrant'
        ? vectorProvisioningMode === 'PLATFORM_MANAGED'
          ? true
          : vectorStoragePosture === 'SHARED'
            ? false
            : readBoolean(record, 'qdrantManagedCollectionsEnabled')
        : readBoolean(record, 'qdrantManagedCollectionsEnabled'),
    qdrantCloudAccountId: readString(record, 'qdrantCloudAccountId'),
    qdrantCloudProviderId: readString(record, 'qdrantCloudProviderId', DEFAULT_PROVIDER_FORM_STATE.qdrantCloudProviderId),
    qdrantCloudRegionId: readString(record, 'qdrantCloudRegionId'),
    qdrantCloudPackageId: readString(record, 'qdrantCloudPackageId'),
    qdrantCloudClusterNameOverride: readString(record, 'qdrantCloudClusterNameOverride'),
    pineconeEnvironment: readString(record, 'pineconeEnvironment'),
    pineconeIndexName: readString(record, 'pineconeIndexName'),
    pineconeProjectId: readString(record, 'pineconeProjectId'),
    pineconeApiHost: readString(record, 'pineconeApiHost'),
    pineconeDimensions: readString(record, 'pineconeDimensions', DEFAULT_PROVIDER_FORM_STATE.pineconeDimensions),
    pineconeNamespacePrefix: readString(record, 'pineconeNamespacePrefix'),
    pineconeManagedIndexEnabled:
      vectorProvisioningMode === 'PLATFORM_MANAGED'
      || readBoolean(record, 'pineconeManagedIndexEnabled'),
    pineconeCloud: readString(record, 'pineconeCloud', DEFAULT_PROVIDER_FORM_STATE.pineconeCloud),
    pineconeRegion: readString(record, 'pineconeRegion', DEFAULT_PROVIDER_FORM_STATE.pineconeRegion),
    pineconeMetric: readString(record, 'pineconeMetric', DEFAULT_PROVIDER_FORM_STATE.pineconeMetric),
    pineconeDeletionProtectionEnabled: readBoolean(record, 'pineconeDeletionProtectionEnabled'),
    weaviateScheme: readString(record, 'weaviateScheme', DEFAULT_PROVIDER_FORM_STATE.weaviateScheme),
    weaviateHost: readString(record, 'weaviateHost'),
    weaviatePort: readString(record, 'weaviatePort', DEFAULT_PROVIDER_FORM_STATE.weaviatePort),
    weaviateTimeout: readString(record, 'weaviateTimeout'),
    weaviateConsistencyLevelStrong: readBoolean(record, 'weaviateConsistencyLevelStrong'),
    weaviateClassPrefix: readString(record, 'weaviateClassPrefix'),
    weaviateTenantName: readString(record, 'weaviateTenantName'),
    weaviateNativeMultiTenancyEnabled:
      vectorStrategy === 'weaviate'
        ? vectorStoragePosture === 'SHARED' || readBoolean(record, 'weaviateNativeMultiTenancyEnabled')
        : readBoolean(record, 'weaviateNativeMultiTenancyEnabled'),
    milvusHost: readString(record, 'milvusHost'),
    milvusPort: readString(
      record,
      'milvusPort',
      vectorProvisioningMode === 'PLATFORM_MANAGED' ? '443' : DEFAULT_PROVIDER_FORM_STATE.milvusPort,
    ),
    milvusDatabaseName: readString(record, 'milvusDatabaseName', DEFAULT_PROVIDER_FORM_STATE.milvusDatabaseName),
    milvusTimeout: readString(record, 'milvusTimeout'),
    milvusSecure:
      vectorProvisioningMode === 'PLATFORM_MANAGED'
      || readBoolean(record, 'milvusSecure'),
    milvusFlushOnWrite: readBoolean(record, 'milvusFlushOnWrite'),
    milvusCollectionPrefix: readString(record, 'milvusCollectionPrefix'),
    zillizCloudProjectId: readString(record, 'zillizCloudProjectId'),
    zillizCloudRegionId: readString(record, 'zillizCloudRegionId'),
    zillizCloudClusterPlan: readString(record, 'zillizCloudClusterPlan', DEFAULT_PROVIDER_FORM_STATE.zillizCloudClusterPlan),
    zillizCloudCuType: readString(record, 'zillizCloudCuType'),
    zillizCloudCuSize: readString(record, 'zillizCloudCuSize'),
    zillizCloudClusterNameOverride: readString(record, 'zillizCloudClusterNameOverride'),
  }
}

function buildSummaryItems(form: ProviderFormState): SummaryItem[] {
  const llmProviders = selectedLlmProviders(form)
  const usesOpenAi = llmProviders.includes('openai') || form.embeddingProvider === 'openai'
  const usesAzure = llmProviders.includes('azure') || form.embeddingProvider === 'azure'
  const usesAnthropic = llmProviders.includes('anthropic')
  const usesCohere = llmProviders.includes('cohere') || form.embeddingProvider === 'cohere'
  const usesGemini = llmProviders.includes('gemini') || form.embeddingProvider === 'gemini'
  const items: SummaryItem[] = [
    { label: 'LLM provider', value: form.llmProvider.trim() || 'Not configured' },
    { label: 'Embedding provider', value: form.embeddingProvider.trim() || 'Not configured' },
    { label: 'Vector strategy', value: form.vectorStrategy.trim() || 'Not configured' },
    { label: 'Vector provisioning mode', value: form.vectorProvisioningMode.trim() || 'Not configured' },
    { label: 'Vector storage posture', value: form.vectorStoragePosture.trim() || 'Not configured' },
    { label: 'Runtime profile', value: form.runtimeProfile.trim() || 'Not configured' },
    { label: 'Connector profile', value: form.connectorProfile.trim() || 'Not configured' },
    { label: 'Connector placement', value: form.connectorPlacement === 'EMBEDDED' ? 'Embedded' : 'Separate' },
    { label: 'Fallback enabled', value: String(form.enableFallback) },
    { label: 'Extraction recovery', value: form.semanticRecoveryExtractionFailure },
    { label: 'Missing target recovery', value: form.semanticRecoveryMissingTarget },
    { label: 'Missing source recovery', value: form.semanticRecoveryMissingVectorSpace },
    { label: 'Invalid source recovery', value: form.semanticRecoveryInvalidVectorSpace },
    { label: 'Unknown action recovery', value: form.semanticRecoveryUnknownAction },
    { label: 'Action-domain mismatch', value: form.semanticRecoveryActionDomainMismatch },
    { label: 'No-evidence recovery', value: form.semanticRecoveryAdvancedNoEvidence },
  ]

  if (form.orchestrationLlmProvider.trim()) {
    items.push({ label: 'Orchestration provider', value: form.orchestrationLlmProvider.trim() })
  }
  if (form.generationLlmProvider.trim()) {
    items.push({ label: 'Generation provider', value: form.generationLlmProvider.trim() })
  }
  if (usesAzure) {
    items.push({ label: 'Azure endpoint', value: form.azureEndpoint.trim() || 'Not configured' })
    items.push({ label: 'Azure API version', value: form.azureApiVersion.trim() || 'Not configured' })
  }
  if (usesOpenAi) {
    items.push({ label: 'OpenAI base URL', value: form.openaiBaseUrl.trim() || 'Default provider endpoint' })
    items.push({ label: 'OpenAI LLM model', value: form.openaiModel.trim() || 'Default' })
    items.push({ label: 'OpenAI embedding model', value: form.openaiEmbeddingModel.trim() || 'Default' })
    items.push({ label: 'OpenAI embedding dimensions', value: form.openaiEmbeddingDimensions.trim() || '1536' })
  }
  if (usesAnthropic) {
    items.push({ label: 'Anthropic base URL', value: form.anthropicBaseUrl.trim() || 'Default provider endpoint' })
    items.push({ label: 'Anthropic model', value: form.anthropicModel.trim() || 'Default' })
  }
  if (llmProviders.includes('azure')) {
    items.push({ label: 'Azure LLM deployment', value: form.azureDeploymentName.trim() || 'Not configured' })
  }
  if (form.embeddingProvider === 'azure') {
    items.push({ label: 'Azure embedding deployment', value: form.azureEmbeddingDeploymentName.trim() || 'Not configured' })
  }
  if (usesCohere) {
    items.push({ label: 'Cohere base URL', value: form.cohereBaseUrl.trim() || 'Default provider endpoint' })
    items.push({ label: 'Cohere LLM model', value: form.cohereModel.trim() || 'Default' })
    items.push({ label: 'Cohere embedding model', value: form.cohereEmbeddingModel.trim() || 'Default' })
  }
  if (usesGemini) {
    items.push({ label: 'Gemini base URL', value: form.geminiBaseUrl.trim() || 'Default provider endpoint' })
    items.push({ label: 'Gemini LLM model', value: form.geminiModel.trim() || 'Default' })
    items.push({ label: 'Gemini embedding model', value: form.geminiEmbeddingModel.trim() || 'Default' })
  }
  if (form.embeddingProvider === 'onnx') {
    items.push({ label: 'ONNX model alias', value: form.onnxModelAlias.trim() || 'all-MiniLM-L6-v2' })
    items.push({ label: 'ONNX max sequence length', value: form.onnxMaxSequenceLength.trim() || '512' })
    items.push({ label: 'ONNX GPU acceleration', value: String(form.onnxUseGpu) })
  }
  if (form.vectorStrategy === 'qdrant') {
    items.push({ label: 'Qdrant provisioning', value: form.vectorProvisioningMode.trim() || 'EXTERNAL_EXISTING' })
    if (form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
      items.push({ label: 'Qdrant Cloud provider', value: form.qdrantCloudProviderId.trim() || 'aws' })
      items.push({ label: 'Qdrant Cloud region', value: form.qdrantCloudRegionId.trim() || 'Not configured' })
      items.push({ label: 'Qdrant Cloud account', value: form.qdrantCloudAccountId.trim() || 'Auto-resolve' })
      items.push({ label: 'Qdrant Cloud package', value: form.qdrantCloudPackageId.trim() || 'Auto-select' })
      items.push({ label: 'Qdrant cluster name', value: form.qdrantCloudClusterNameOverride.trim() || `Derived from ${deploymentTerm.lowercase} id` })
    } else {
      items.push({ label: 'Qdrant host', value: form.qdrantHost.trim() || 'Not configured' })
      items.push({ label: 'Qdrant port', value: form.qdrantPort.trim() || '6333' })
      items.push({ label: 'Qdrant gRPC port', value: form.qdrantGrpcPort.trim() || '6334' })
    }
    items.push({ label: 'Qdrant timeout (s)', value: form.qdrantTimeout.trim() || 'Default 30' })
    items.push({ label: 'Prefer gRPC', value: String(form.qdrantPreferGrpc) })
    if (form.qdrantCollectionPrefix.trim()) {
      items.push({ label: 'Qdrant collection prefix', value: form.qdrantCollectionPrefix.trim() })
    }
    items.push({ label: 'Platform-managed collections', value: String(form.vectorProvisioningMode === 'PLATFORM_MANAGED' || form.qdrantManagedCollectionsEnabled) })
  }
  if (form.vectorStrategy === 'pinecone') {
    items.push({ label: 'Pinecone provisioning', value: form.vectorProvisioningMode.trim() || 'Not configured' })
    items.push({ label: 'Pinecone index', value: form.pineconeIndexName.trim() || 'Derived from API host or not configured' })
    items.push({ label: 'Pinecone dimensions', value: form.pineconeDimensions.trim() || '1536' })
    items.push({ label: 'Pinecone cloud', value: form.pineconeCloud.trim() || 'aws' })
    items.push({ label: 'Pinecone region', value: form.pineconeRegion.trim() || 'us-east-1' })
    items.push({ label: 'Pinecone metric', value: form.pineconeMetric.trim() || 'cosine' })
    items.push({ label: 'Deletion protection', value: String(form.pineconeDeletionProtectionEnabled) })
    if (form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
      items.push({ label: 'Pinecone API host', value: form.pineconeApiHost.trim() || 'Resolved during apply' })
    } else {
      items.push({ label: 'Pinecone environment', value: form.pineconeEnvironment.trim() || 'Not configured' })
      items.push({ label: 'Pinecone project ID', value: form.pineconeProjectId.trim() || 'Not configured' })
      items.push({ label: 'Pinecone API host', value: form.pineconeApiHost.trim() || 'Not configured' })
    }
    if (form.pineconeNamespacePrefix.trim()) {
      items.push({ label: 'Pinecone namespace prefix', value: form.pineconeNamespacePrefix.trim() })
    }
  }
  if (form.vectorStrategy === 'weaviate') {
    items.push({ label: 'Weaviate provisioning', value: form.vectorProvisioningMode.trim() || 'EXTERNAL_EXISTING' })
    items.push({ label: 'Weaviate scheme', value: form.weaviateScheme.trim() || 'https' })
    items.push({ label: 'Weaviate host', value: form.weaviateHost.trim() || 'Not configured' })
    items.push({ label: 'Weaviate port', value: form.weaviatePort.trim() || '443' })
    items.push({ label: 'Weaviate timeout (s)', value: form.weaviateTimeout.trim() || 'Default 30' })
    items.push({ label: 'Strong consistency', value: String(form.weaviateConsistencyLevelStrong) })
    items.push({ label: 'Native multi-tenancy', value: String(form.weaviateNativeMultiTenancyEnabled) })
    if (form.weaviateClassPrefix.trim()) {
      items.push({ label: 'Weaviate class prefix', value: form.weaviateClassPrefix.trim() })
    }
    if (form.weaviateTenantName.trim()) {
      items.push({ label: 'Weaviate tenant', value: form.weaviateTenantName.trim() })
    }
  }
  if (form.vectorStrategy === 'milvus') {
    items.push({ label: 'Milvus provisioning', value: form.vectorProvisioningMode.trim() || 'EXTERNAL_EXISTING' })
    if (form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
      items.push({ label: 'Zilliz project ID', value: form.zillizCloudProjectId.trim() || 'Not configured' })
      items.push({ label: 'Zilliz region ID', value: form.zillizCloudRegionId.trim() || 'Not configured' })
      items.push({ label: 'Zilliz plan', value: form.zillizCloudClusterPlan.trim() || 'Serverless' })
      items.push({ label: 'Zilliz cluster name', value: form.zillizCloudClusterNameOverride.trim() || `Derived from ${deploymentTerm.lowercase} id` })
      if (['Standard', 'Enterprise'].includes(form.zillizCloudClusterPlan.trim())) {
        items.push({ label: 'Zilliz CU type', value: form.zillizCloudCuType.trim() || 'Not configured' })
        items.push({ label: 'Zilliz CU size', value: form.zillizCloudCuSize.trim() || 'Not configured' })
      }
      items.push({ label: 'Resolved Milvus host', value: form.milvusHost.trim() || 'Resolved during apply' })
      items.push({ label: 'Resolved Milvus port', value: form.milvusPort.trim() || '443' })
    } else {
      items.push({ label: 'Milvus host', value: form.milvusHost.trim() || 'Not configured' })
      items.push({ label: 'Milvus port', value: form.milvusPort.trim() || '19530' })
    }
    items.push({ label: 'Milvus database', value: form.milvusDatabaseName.trim() || 'default' })
    items.push({ label: 'Milvus timeout (s)', value: form.milvusTimeout.trim() || 'Default 30' })
    items.push({ label: 'Secure transport', value: String(form.milvusSecure) })
    items.push({ label: 'Flush on write', value: String(form.milvusFlushOnWrite) })
    if (form.milvusCollectionPrefix.trim()) {
      items.push({ label: 'Milvus collection prefix', value: form.milvusCollectionPrefix.trim() })
    }
  }

  return items
}

function providerFormsEqual(left: ProviderFormState, right: ProviderFormState): boolean {
  return providerFormKeys.every((key) => left[key] === right[key])
}

function applyMilvusProvisioningConfig(config: Record<string, unknown>, form: ProviderFormState, baseConfig: unknown): void {
  const leavingManagedMilvus = form.vectorStrategy === 'milvus' && form.vectorProvisioningMode === 'EXTERNAL_EXISTING'
    && isRecord(baseConfig) && baseConfig.vectorStrategy === 'milvus' && baseConfig.vectorProvisioningMode === 'PLATFORM_MANAGED'
  if (form.vectorStrategy === 'milvus' && form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
    config.milvusExternalBindingRequired = false
    config.milvusAuthenticationType = 'USERNAME_PASSWORD'
    config.vectorStoragePosture = 'DEDICATED'
    config.milvusPort = '443'
    config.milvusSecure = true
    // Apply resolves the owned managed endpoint and issues its own credentials.
    delete config.milvusHost
    delete config.milvusRuntimeTokenSecretName
    delete config.milvusRuntimeUsernameSecretName
    delete config.milvusRuntimePasswordSecretName
  } else if (leavingManagedMilvus) {
    config.milvusExternalBindingRequired = false
    config.milvusAuthenticationType = 'USERNAME_PASSWORD'
    delete config.milvusRuntimeTokenSecretName
    delete config.milvusRuntimeUsernameSecretName
    delete config.milvusRuntimePasswordSecretName
    if (!form.milvusHost.trim()) delete config.milvusHost
  } else if (form.vectorStrategy !== 'milvus' && 'milvusExternalBindingRequired' in config) {
    config.milvusExternalBindingRequired = false
  }
}

function currentContextRecoveryPolicy(value: string): string {
  return ['LLM_REPAIR_THEN_FAIL', 'LLM_REPAIR_THEN_CLARIFY'].includes(value)
    ? 'LLM_REPAIR_THEN_CONTEXT_ANSWER' : value
}

function buildProviderConfigDraft(baseConfig: unknown, form: ProviderFormState): Record<string, unknown> {
  const nextConfig = cloneJson(isRecord(baseConfig) ? baseConfig : {}) as Record<string, unknown>
  providerFormKeys.forEach((key) => {
    if (key in RETRIEVAL_FIELDS || SEMANTIC_RECOVERY_FORM_KEYS.has(key) || key === 'decisionRecoveryMaxRepairRounds'
      || key === 'decisionRecoveryRepairAdmissionTimeoutMs') {
      return
    }
    const value = form[key]
    if (key === 'connectorPlacement' && value === 'SEPARATE' && !(key in nextConfig)) return
    nextConfig[key] = typeof value === 'string' ? value.trim() : value
  })
  nextConfig.decisionRecovery = {
    ...(isRecord(nextConfig.decisionRecovery) ? nextConfig.decisionRecovery : {}),
    maxRepairRounds: form.decisionRecoveryMaxRepairRounds.trim() === ''
      ? null : Number(form.decisionRecoveryMaxRepairRounds),
    repairAdmissionTimeoutMs: form.decisionRecoveryRepairAdmissionTimeoutMs.trim() === ''
      ? null : Number(form.decisionRecoveryRepairAdmissionTimeoutMs),
  }
  const orchestrationModeOverrides = cloneJson(
    isRecord(nextConfig.orchestrationModeOverrides) ? nextConfig.orchestrationModeOverrides : {},
  ) as Record<string, unknown>
  const executorOverrides = cloneJson(
    isRecord(orchestrationModeOverrides.executor) ? orchestrationModeOverrides.executor : {},
  ) as Record<string, unknown>
  executorOverrides.semanticRecovery = {
    ...(isRecord(executorOverrides.semanticRecovery) ? executorOverrides.semanticRecovery : {}),
    extractionFailure: form.semanticRecoveryExtractionFailure,
    missingTarget: form.semanticRecoveryMissingTarget,
    missingVectorSpace: form.semanticRecoveryMissingVectorSpace,
    invalidVectorSpace: form.semanticRecoveryInvalidVectorSpace,
    unknownAction: form.semanticRecoveryUnknownAction,
    actionDomainMismatch: form.semanticRecoveryActionDomainMismatch,
    advancedNoEvidence: form.semanticRecoveryAdvancedNoEvidence,
  }
  applyRetrievalForm(executorOverrides, form)
  if (form.knowledgeRetrieval.trim()) nextConfig.knowledgeRetrieval = JSON.parse(form.knowledgeRetrieval)
  else delete nextConfig.knowledgeRetrieval
  orchestrationModeOverrides.executor = executorOverrides
  nextConfig.orchestrationModeOverrides = orchestrationModeOverrides
  nextConfig.vectorStoragePosture = normalizeVectorStoragePosture(
    form.vectorStrategy,
    form.vectorProvisioningMode,
    form.vectorStoragePosture,
  )
  if (form.vectorStrategy === 'qdrant' && form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
    nextConfig.qdrantManagedCollectionsEnabled = true
    nextConfig.qdrantHost = ''
  }
  if (form.vectorStrategy !== 'qdrant') {
    nextConfig.qdrantCollectionPrefix = ''
  }
  if (form.vectorStrategy === 'qdrant' && nextConfig.vectorStoragePosture === 'SHARED') {
    nextConfig.qdrantManagedCollectionsEnabled = false
  }
  if (form.vectorStrategy === 'qdrant' && form.vectorProvisioningMode !== 'PLATFORM_MANAGED') {
    nextConfig.qdrantCloudAccountId = ''
    nextConfig.qdrantCloudRegionId = ''
    nextConfig.qdrantCloudPackageId = ''
    nextConfig.qdrantCloudClusterNameOverride = ''
  }
  if (form.vectorStrategy === 'pinecone' && form.vectorProvisioningMode === 'PLATFORM_MANAGED') {
    nextConfig.pineconeManagedIndexEnabled = true
    nextConfig.pineconeEnvironment = ''
    nextConfig.pineconeProjectId = ''
    nextConfig.pineconeApiHost = ''
  }
  if (form.vectorStrategy !== 'pinecone') {
    nextConfig.pineconeNamespacePrefix = ''
  }
  if (form.vectorStrategy === 'pinecone' && form.vectorProvisioningMode !== 'PLATFORM_MANAGED') {
    nextConfig.pineconeManagedIndexEnabled = false
  }
  if (form.vectorStrategy !== 'weaviate') {
    nextConfig.weaviateClassPrefix = ''
    nextConfig.weaviateTenantName = ''
    nextConfig.weaviateNativeMultiTenancyEnabled = false
  }
  if (form.vectorStrategy === 'weaviate' && nextConfig.vectorStoragePosture === 'SHARED') {
    nextConfig.weaviateNativeMultiTenancyEnabled = true
  }
  applyMilvusProvisioningConfig(nextConfig, form, baseConfig)
  if (form.vectorStrategy !== 'milvus') {
    nextConfig.milvusCollectionPrefix = ''
  }
  if (form.vectorStrategy === 'milvus' && form.vectorProvisioningMode !== 'PLATFORM_MANAGED') {
    nextConfig.zillizCloudProjectId = ''
    nextConfig.zillizCloudRegionId = ''
    nextConfig.zillizCloudClusterPlan = 'Serverless'
    nextConfig.zillizCloudCuType = ''
    nextConfig.zillizCloudCuSize = ''
    nextConfig.zillizCloudClusterNameOverride = ''
  }
  // Unset optional fields must be absent, not malformed numeric/string overrides.
  for (const [key, value] of Object.entries(nextConfig)) {
    if (typeof value === 'string' && !value.trim()) delete nextConfig[key]
  }
  return nextConfig
}

// Apply only the form delta, not defaults or normalization of unrelated saved settings.
function buildFocusedProviderConfigDraft(baseConfig: unknown, saved: ProviderFormState, form: ProviderFormState) {
  const next = cloneJson(isRecord(baseConfig) ? baseConfig : {})
  const before = buildProviderConfigDraft(baseConfig, saved)
  const after = buildProviderConfigDraft(baseConfig, form)
  const applyDelta = (target: Record<string, unknown>, previous: Record<string, unknown>, updated: Record<string, unknown>) => {
    for (const key of new Set([...Object.keys(previous), ...Object.keys(updated)])) {
      if (JSON.stringify(previous[key]) === JSON.stringify(updated[key])) continue
      if (isRecord(previous[key]) && isRecord(updated[key])) {
        const child = isRecord(target[key]) ? target[key] : {}
        applyDelta(child, previous[key], updated[key])
        target[key] = child
      } else if (key in updated) target[key] = updated[key]
      else delete target[key]
    }
  }
  applyDelta(next, before, after)
  const vectorModeChanged = saved.vectorStrategy !== form.vectorStrategy
    || saved.vectorProvisioningMode !== form.vectorProvisioningMode
    || saved.vectorStoragePosture !== form.vectorStoragePosture
  const milvusSettingsChanged = providerFormKeys.some(key =>
    (key.startsWith('milvus') || key.startsWith('zillizCloud')) && saved[key] !== form[key])
  if (vectorModeChanged || milvusSettingsChanged) applyMilvusProvisioningConfig(next, form, baseConfig)
  return next
}

function chipColorForStatus(status: string): 'default' | 'error' | 'info' | 'success' | 'warning' {
  if (status === 'READY' || status === 'PASSED') {
    return 'success'
  }
  if (status === 'BLOCKED' || status === 'FAILED' || status === 'ERROR' || status === 'MISSING') {
    return 'error'
  }
  if (status === 'WARNING') {
    return 'warning'
  }
  if (status === 'SKIPPED') {
    return 'default'
  }
  return 'info'
}

function describeEffectiveResolution(resolution?: DeploymentSecretResolutionSummary | null): string {
  if (!resolution) {
    return `No ${deploymentTerm.lowercase}-aware secret resolution details were returned.`
  }
  const segments = [
    resolution.resolved ? 'Resolved' : 'Unresolved',
    deploymentEnumLabel(resolution.scopeType ?? 'No scope'),
    resolution.bindingMode ?? 'No binding mode',
    resolution.secretName ?? 'No primary secret',
  ]
  if (resolution.secondarySecretName) {
    segments.push(`Secondary ${resolution.secondarySecretName}`)
  }
  if (resolution.fallbackUsed) {
    segments.push('Fallback used')
  }
  if (resolution.diagnosticMessage) {
    segments.push(resolution.diagnosticMessage)
  }
  return segments.join(' · ')
}

function describeOverrideActionNeeded(secret: DeploymentSecretUsageItemSummary): string | null {
  const resolution = secret.effectiveResolution
  if (!resolution) {
    return null
  }
  if (!resolution.resolved) {
    return resolution.diagnosticMessage
      ?? `${secret.displayName} is not resolving for this ${deploymentTerm.lowercase}. Review Security -> ${deploymentTerm.singular} provider overrides.`
  }
  return null
}

export type ProviderSettingsView = 'all' | 'models' | 'storage' | 'technical-files'
export type ProviderTechnicalSection = 'wiring' | 'providers' | 'recovery' | 'readiness' | 'json'
const searchSetupTasks = [
  { id: 'engine', label: 'Search service', title: 'Where your knowledge is searched', description: 'Choose the vector search engine and how it is hosted.', Icon: StorageOutlined },
  { id: 'embedding', label: 'Embedding model', title: 'Match questions to relevant knowledge', description: 'Choose the model used to represent your content for semantic search.', Icon: AutoAwesomeOutlined },
  { id: 'connection', label: 'Service connection', title: 'Connect your search service', description: 'Configure the selected vector service. Document-file storage stays under Storage & uploads.', Icon: CableOutlined },
  { id: 'answers', label: 'Answers & sources', title: 'Bring tools and knowledge together', description: 'Choose how read tools cooperate with your approved knowledge.', Icon: AccountTreeOutlined },
  { id: 'isolation', label: 'Customer separation', title: 'Keep customer knowledge separate', description: 'Review the customer boundary and the storage scope used by this Smart Brain.', Icon: ShieldOutlined },
] as const
const searchEngineLabels: Record<string, string> = { lucene: 'Lucene', memory: 'Memory', qdrant: 'Qdrant', pinecone: 'Pinecone', weaviate: 'Weaviate', milvus: 'Milvus' }
const embeddingProviderLabels: Record<string, string> = { openai: 'OpenAI', azure: 'Azure OpenAI', cohere: 'Cohere', gemini: 'Gemini', onnx: 'ONNX' }
type ProvidersPageProps = { configurationOnly?: boolean; brainId?: string; view?: ProviderSettingsView; technicalSection?: ProviderTechnicalSection }

export function ProvidersPage({ configurationOnly = false, brainId, view = 'all', technicalSection }: ProvidersPageProps) {
  return brainId
    ? <BrainProvidersEditor key={brainId} brainId={brainId} view={view} technicalSection={technicalSection} />
    : <LegacyProvidersEditor configurationOnly={configurationOnly} />
}

function BrainProvidersEditor({ brainId, view, technicalSection }: { brainId: string; view: ProviderSettingsView; technicalSection?: ProviderTechnicalSection }) {
  const query = useQuery({ queryKey: ['deployment-workspace', brainId], queryFn: () => fetchDeploymentWorkspace(brainId) })
  if (query.isError && !query.data) return <Alert severity="error">{query.error.message}</Alert>
  if (!query.data) return <Typography color="text.secondary">Loading settings access...</Typography>
  return <>
    {query.isError && <Alert severity="error">{query.error.message}</Alert>}
    <ProvidersEditor selectedDeploymentId={brainId} selectedDeploymentSummary={query.data.deployment}
      workspace={query.data} configurationOnly scoped view={view} technicalSection={technicalSection} />
  </>
}

function LegacyProvidersEditor({ configurationOnly }: { configurationOnly: boolean }) {
  const { selectedDeploymentId, selectedDeploymentSummary, workspace } = useDeploymentWorkspace()
  return <ProvidersEditor key={selectedDeploymentId} selectedDeploymentId={selectedDeploymentId}
    selectedDeploymentSummary={selectedDeploymentSummary} workspace={workspace} configurationOnly={configurationOnly} />
}

function LegacyProviderEditorRegistration({ state }: { state: Parameters<typeof useDeploymentWorkspaceEditorState>[0] }) {
  useDeploymentWorkspaceEditorState(state)
  return null
}

function ProvidersEditor({ selectedDeploymentId, selectedDeploymentSummary, workspace, configurationOnly,
  scoped = false, view = 'all', technicalSection }: {
  selectedDeploymentId: string; selectedDeploymentSummary: Pick<DeploymentSummary, 'binding'> | null;
  workspace: DeploymentWorkspaceSummary | null; configurationOnly: boolean; scoped?: boolean; view?: ProviderSettingsView; technicalSection?: ProviderTechnicalSection
}) {
  const queryClient = useQueryClient()
  const setupChecks = useBrainSetupChecks(selectedDeploymentId, { enabled: false })
  const brainWorkspace = useOptionalBrainWorkspace()
  const [formState, setFormState] = useState<ProviderFormState>(DEFAULT_PROVIDER_FORM_STATE)
  const [loadedDraft, setLoadedDraft] = useState<DeploymentDraftResponse | null>(null)
  const [rawProviderValue, setRawProviderValue] = useState<string | null>(null)
  const bufferDirty = useRef(false)
  const [localTechnicalView, setTechnicalView] = useState('wiring')
  const technicalView = technicalSection ?? localTechnicalView
  const [modelView, setModelView] = useState('models')
  const location = useLocation()
  const [storageView, setStorageView] = useState<(typeof searchSetupTasks)[number]['id']>(() =>
    new URLSearchParams(location.search).get('searchTask') === 'answers' ? 'answers' : 'engine')
  const focusedSearch = scoped && view === 'storage'
  const searchTasksRef = useRef<HTMLUListElement>(null)
  useEffect(() => {
    const list = searchTasksRef.current
    const selected = list?.querySelector('[aria-pressed="true"]')
    if (list && selected && list.scrollWidth > list.clientWidth) {
      const item = selected.getBoundingClientRect(), container = list.getBoundingClientRect()
      if (item.left < container.left || item.right > container.right) list.scrollLeft += item.left - container.left
    }
  }, [focusedSearch, storageView])
  const searchTask = searchSetupTasks.find(item => item.id === storageView)!
  const showModels = view === 'all' || (view === 'models' && modelView === 'models')
  const showModelRouting = view === 'all' || (view === 'models' && modelView === 'routing')
  const showStorage = view === 'all' || view === 'storage'
  const showSearchEngine = showStorage && (!focusedSearch || storageView === 'engine')
  const showSearchEmbedding = showStorage && (!focusedSearch || storageView === 'embedding')
  const showVectorConnection = showStorage && (!focusedSearch || storageView === 'connection')
  const showSearchIsolation = showStorage && (!focusedSearch || storageView === 'isolation')
  const showRetrievalSettings = showStorage && (!focusedSearch || storageView === 'answers')
  const showWiring = view === 'all' || (view === 'technical-files' && technicalView === 'wiring')
  const showRecovery = view === 'all' || (view === 'technical-files' && technicalView === 'recovery')
  const showReadiness = view === 'all' || (view === 'technical-files' && technicalView === 'readiness')
  const showProviderDetails = view === 'technical-files' && technicalView === 'providers'
  const showRaw = view === 'technical-files' && technicalView === 'json'
  const showLlmConfiguration = showModels || showProviderDetails
  const showEmbeddingConfiguration = showSearchEmbedding || showProviderDetails
  const showProviderParameters = view === 'all' || showProviderDetails
  const showProviderConnections = showProviderParameters || showSearchEmbedding
  const canEdit = workspace?.access.canEdit ?? false

  const draftQuery = useQuery({
    queryKey: ['deployment-draft', selectedDeploymentId],
    queryFn: () => fetchDeploymentDraft(selectedDeploymentId),
    enabled: selectedDeploymentId.length > 0,
  })

  useEffect(() => {
    if (draftQuery.data && !bufferDirty.current) {
      setLoadedDraft(draftQuery.data)
      setRawProviderValue(null)
      setFormState(readProviderForm(draftQuery.data.providerConfig))
    }
  }, [draftQuery.data])

  const summaryItems = useMemo(() => buildSummaryItems(formState), [formState])
  const entityTypes = useMemo(() => readEntityTypes(loadedDraft?.entityConfig), [loadedDraft?.entityConfig])
  const managedVectorDraftSummary = useMemo(
    () => buildManagedVectorDraftSummary(formState, entityTypes),
    [entityTypes, formState],
  )
  const selectedLlmProviderSet = useMemo(() => new Set(selectedLlmProviders(formState)), [formState])
  const usesOpenAiProvider = (showLlmConfiguration && selectedLlmProviderSet.has('openai')) || (showEmbeddingConfiguration && formState.embeddingProvider === 'openai')
  const usesAzureProvider = (showLlmConfiguration && selectedLlmProviderSet.has('azure')) || (showEmbeddingConfiguration && formState.embeddingProvider === 'azure')
  const usesAnthropicProvider = showLlmConfiguration && selectedLlmProviderSet.has('anthropic')
  const usesCohereProvider = (showLlmConfiguration && selectedLlmProviderSet.has('cohere')) || (showEmbeddingConfiguration && formState.embeddingProvider === 'cohere')
  const usesGeminiProvider = (showLlmConfiguration && selectedLlmProviderSet.has('gemini')) || (showEmbeddingConfiguration && formState.embeddingProvider === 'gemini')
  const savedFormState = useMemo(
    () => readProviderForm(loadedDraft?.providerConfig),
    [loadedDraft?.providerConfig],
  )
  const structuredDirty = useMemo(
    () => (loadedDraft ? !providerFormsEqual(formState, savedFormState) : false),
    [loadedDraft, formState, savedFormState],
  )
  const rawDirty = rawProviderValue !== null && rawProviderValue !== JSON.stringify(loadedDraft?.providerConfig, null, 2)
  const rawProvider = useMemo(() => {
    if (rawProviderValue === null) return { config: null, error: null }
    try {
      const config: unknown = JSON.parse(rawProviderValue)
      // The draft API requires an object; semantic validation remains server-owned.
      return isRecord(config) ? { config, error: null }
        : { config: null, error: 'Provider configuration must be a JSON object.' }
    } catch (error) {
      return { config: null, error: error instanceof Error ? error.message : 'Invalid provider JSON.' }
    }
  }, [rawProviderValue])
  const draftDirty = structuredDirty || rawDirty
  const retrievalErrors = retrievalFormKeys.filter(key => formState[key] !== savedFormState[key])
    .map(key => retrievalInputError(key, formState[key])).filter((error): error is string => Boolean(error))
  bufferDirty.current = draftDirty
  const editorState = useMemo(
    () => ({
      dirty: draftDirty,
      label: 'Provider config',
      description: draftDirty
        ? `Provider profile edits exist only in the current browser buffer until you save the ${deploymentTerm.lowercase} draft.`
        : `Provider profile editor matches the saved ${deploymentTerm.lowercase} draft.`,
    }),
    [draftDirty],
  )

  const secretUsageQuery = useQuery({
    queryKey: ['deployment-secret-usage', selectedDeploymentId],
    queryFn: () => fetchDeploymentSecretUsage(selectedDeploymentId),
    enabled: selectedDeploymentId.length > 0 && (showReadiness || showStorage),
  })

  const validationQuery = useQuery({
    queryKey: ['deployment-validation', loadedDraft?.id],
    queryFn: () => validateDeploymentDraft(loadedDraft!.id),
    enabled: Boolean(loadedDraft?.id) && showReadiness,
  })

  const connectivityMutation = useMutation({
    mutationFn: (providerConfig?: unknown) => (
      providerConfig != null
        ? probeDeploymentProviderConnectivity(selectedDeploymentId, { providerConfig })
        : fetchDeploymentProviderConnectivity(selectedDeploymentId)
    ),
  })

  useEffect(() => {
    connectivityMutation.reset()
  }, [selectedDeploymentId, draftQuery.data?.id])

  const providerValidationIssues = useMemo(
    () => validationQuery.data?.issues.filter((issue) => issue.section === 'providers') ?? [],
    [validationQuery.data],
  )
  const providerSecrets = useMemo(
    () => secretUsageQuery.data?.secrets.filter((secret) =>
      secret.usedByServices.includes('Provider stack') || secret.usedByServices.includes('Vector database'),
    ) ?? [],
    [secretUsageQuery.data],
  )
  const providerOverrideIssues = useMemo(
    () => providerSecrets
      .map((secret) => ({
        secret,
        message: describeOverrideActionNeeded(secret),
      }))
      .filter((item): item is { secret: DeploymentSecretUsageItemSummary; message: string } => item.message != null),
    [providerSecrets],
  )
  const providerSetupGuides = useMemo(
    () => buildVendorSetupGuides(formState, entityTypes, providerSecrets),
    [entityTypes, formState, providerSecrets],
  )
  const sharedVectorHandlePreview = useMemo(
    () => buildSharedVectorHandlePreview(formState, selectedDeploymentSummary),
    [formState, selectedDeploymentSummary],
  )

  const saveMutation = useMutation({
    mutationFn: ({ draftId, providerConfig }: { draftId: string; providerConfig: unknown }) =>
      updateDeploymentDraft(draftId, { providerConfig }),
    onSuccess: async (data, variables) => {
      bufferDirty.current = false
      setLoadedDraft(data)
      setRawProviderValue(null)
      setFormState(readProviderForm(data.providerConfig))
      queryClient.setQueryData(['deployment-draft', selectedDeploymentId], data)
      connectivityMutation.reset()
      setupChecks.runAfterSave(data.deploymentId)
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['deployment-draft', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-validation', variables.draftId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-secret-usage', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-workspace', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployments'] }),
      ])
    },
  })

  const handleFieldChange = <K extends keyof ProviderFormState>(key: K, value: ProviderFormState[K]) => {
    if (!canEdit || saveMutation.isPending || !loadedDraft) return
    saveMutation.reset()
    setFormState((previous) => {
      if (key === 'vectorStrategy') {
        return syncVectorStrategy(previous, String(value))
      }
      if (key === 'vectorProvisioningMode') {
        return syncProvisioningMode(previous, String(value))
      }
      if (key === 'vectorStoragePosture') {
        return syncVectorStoragePosture(previous, String(value))
      }
      return {
        ...previous,
        [key]: value,
      }
    })
  }

  const handleSave = () => {
    if (!loadedDraft || !canEdit || !draftDirty || saveMutation.isPending) {
      return
    }

    if (rawProvider.error || retrievalErrors.length) return
    const currentConfig = draftQuery.data?.id === loadedDraft.id ? draftQuery.data.providerConfig : loadedDraft.providerConfig
    const nextConfig = rawDirty ? rawProvider.config : buildFocusedProviderConfigDraft(currentConfig, savedFormState, formState)

    return saveMutation.mutateAsync({
      draftId: loadedDraft.id,
      providerConfig: nextConfig,
    })
  }

  const handleDiscard = () => {
    const draft = draftQuery.data ?? loadedDraft
    bufferDirty.current = false
    setRawProviderValue(null)
    if (draft) {
      setLoadedDraft(draft)
      setFormState(readProviderForm(draft.providerConfig))
    }
    saveMutation.reset()
  }

  useBrainEditor(scoped ? {
    retainedNavigationPaths: technicalSection && !rawDirty && brainWorkspace
      ? brainAdvancedSections.filter(item => item.view !== 'json').map(item => brainWorkspace.href(`advanced/${item.path}`).split('?')[0]) : undefined,
    dirty: draftDirty, busy: saveMutation.isPending,
    canSave: canEdit && Boolean(loadedDraft) && draftDirty && !rawProvider.error && !retrievalErrors.length,
    save: async () => { try { await handleSave() } catch { /* The mutation error is shown in the workspace footer. */ } },
    discard: handleDiscard,
    message: saveMutation.isSuccess && !draftDirty ? 'Provider settings saved to draft. Not applied.' : undefined,
    error: rawProvider.error ?? retrievalErrors[0] ?? (saveMutation.isError ? saveMutation.error.message : null),
  } : null)

  const handleRunVendorProbes = () => {
    if (!selectedDeploymentId || retrievalErrors.length) {
      return
    }
    if (draftDirty && canEdit && loadedDraft) {
      connectivityMutation.mutate(scoped
        ? buildFocusedProviderConfigDraft(draftQuery.data?.id === loadedDraft.id ? draftQuery.data.providerConfig : loadedDraft.providerConfig, savedFormState, formState)
        : buildProviderConfigDraft(loadedDraft.providerConfig, formState))
      return
    }
    connectivityMutation.mutate(undefined)
  }

  const retrievalControl = (key: RetrievalFormKey) => {
    const field: RetrievalField = RETRIEVAL_FIELDS[key]
    const value = formState[key]
    const options = field.kind === 'boolean' ? [{ value: 'true', label: 'Enabled' }, { value: 'false', label: 'Disabled' }]
      : field.options ?? []
    const custom = field.kind !== 'number' && value !== '' && !options.some(option => option.value === value)
    const error = value !== savedFormState[key] ? retrievalInputError(key, value) : null
    return <TextField key={key} fullWidth select={field.kind !== 'number'}
      type={field.kind === 'number' ? 'number' : undefined} label={field.label} value={value}
      disabled={!canEdit || saveMutation.isPending || !loadedDraft}
      onChange={event => handleFieldChange(key, event.target.value)} error={Boolean(error)}
      placeholder={field.kind === 'number' ? 'Use runtime default' : undefined}
      InputLabelProps={{ shrink: true }}
      SelectProps={field.kind !== 'number' ? { displayEmpty: true, sx: { '& .MuiSelect-select': { whiteSpace: 'normal', overflowWrap: 'anywhere', minHeight: '1.5em' } } } : undefined}
      inputProps={field.kind === 'number' ? { min: field.min, max: field.max, step: 1 } : undefined}
      helperText={error ?? (custom ? `Saved value retained: ${value}. Choose an option only to replace it.` : field.help)}>
      {field.kind !== 'number' ? [<MenuItem key="inherit" value="">Use runtime default (no override)</MenuItem>,
        ...(custom ? [<MenuItem key="saved" value={value}>Saved value: {value}</MenuItem>] : []),
        ...options.map(option => <MenuItem key={option.value} value={option.value}>{option.label}</MenuItem>)] : null}
    </TextField>
  }

  return (
    <Box data-search-configuration={focusedSearch || undefined} sx={focusedSearch ? { flex: 1, minHeight: 0, minWidth: 0, display: 'flex', flexDirection: { xs: 'column', lg: 'row' }, gap: { xs: 2, lg: 3 } } : undefined}>
    {focusedSearch && <Box component="aside" sx={{ width: { lg: 200 }, flexShrink: 0, minWidth: 0, borderRight: { lg: 1 }, borderBottom: { xs: 1, lg: 0 }, borderColor: 'divider', pr: { lg: 2 } }}>
      <List ref={searchTasksRef} disablePadding aria-label="Search setup tasks" sx={{ display: { xs: 'flex', lg: 'block' }, overflowX: 'auto', maxWidth: '100%', pb: { xs: 1, lg: 0 } }}>
        {searchSetupTasks.map(({ id, label, Icon }) => <ListItemButton key={id} selected={id === storageView} aria-pressed={id === storageView}
          onClick={() => setStorageView(id)} sx={{ minWidth: { xs: 140, lg: 0 }, minHeight: 57, px: 1.25, borderRadius: 1, alignItems: 'flex-start' }}>
          <ListItemIcon sx={{ minWidth: 28, mt: 0.5, color: id === storageView ? 'primary.main' : 'text.secondary' }}><Icon fontSize="small" /></ListItemIcon>
          <ListItemText primary={label} primaryTypographyProps={{ fontSize: 13, fontWeight: id === storageView ? 650 : 500 }} />
        </ListItemButton>)}
      </List>
    </Box>}
    <Box data-search-pane={focusedSearch || undefined} sx={focusedSearch ? { flex: 1, minHeight: 0, minWidth: 0, overflowY: 'auto', overscrollBehavior: 'contain', pb: 2 } : undefined}>
    <ConfigurationSurface><Stack spacing={3} sx={scoped ? {
      '& .MuiCard-root': { border: 0, borderRadius: 0, boxShadow: 'none', background: 'none' },
      '& .MuiCardContent-root': { p: '0 !important', overflow: 'visible' },
      '& > .MuiGrid-container': { m: 0, width: '100%' },
      '& > .MuiGrid-container > .MuiGrid-item': { p: 0 },
    } : undefined}>
      {!scoped ? <LegacyProviderEditorRegistration state={selectedDeploymentId ? editorState : null} /> : null}
      {(setupChecks.data || setupChecks.pending || setupChecks.runError) && <BrainSetupChecks checks={setupChecks} canCheck={canEdit} draftId={loadedDraft?.id} revisionNumber={loadedDraft?.revisionNumber} />}
      {!scoped ? <Box>
        <Typography variant="h4">
          AI providers
        </Typography>
        <Typography variant="body1" color="text.secondary" sx={{ mt: 1.25, maxWidth: 980 }}>
          Choose models and configure the providers connected to this {deploymentTerm.lowercase}.
        </Typography>
      </Box> : null}

      {focusedSearch && <Box>
        <Typography component="h2" fontSize={20} fontWeight={650}>{searchTask.title}</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 0.75 }}>{searchTask.description}</Typography>
        {loadedDraft ? <Stack direction="row" gap={2} flexWrap="wrap" sx={{ mt: 1.5 }}>
          <Typography variant="caption" color="text.secondary">Draft search: {searchEngineLabels[formState.vectorStrategy] ?? formState.vectorStrategy}</Typography>
          <Typography variant="caption" color="text.secondary">Embeddings: {embeddingProviderLabels[formState.embeddingProvider] ?? formState.embeddingProvider}</Typography>
          <Typography variant="caption" color="text.secondary">Scope: {formState.vectorStoragePosture === 'SHARED' ? 'Shared, customer-scoped' : formState.vectorStoragePosture === 'DEDICATED' ? 'Dedicated' : formState.vectorStoragePosture}</Typography>
        </Stack> : <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1.5 }}>
          {draftQuery.isError ? 'Saved search settings could not be loaded.' : 'Loading saved search settings...'}
        </Typography>}
      </Box>}
      {showStorage ? <Box hidden={focusedSearch && !showVectorConnection}>
        <CustomerExistingVectorBinding deploymentId={selectedDeploymentId} targetProfileId={brainWorkspace?.targetProfileId} />
      </Box> : null}
      {focusedSearch && loadedDraft && showVectorConnection && ['lucene', 'memory'].includes(formState.vectorStrategy) && <Alert severity="info">
        This search engine runs inside the AI runtime and has no external service endpoint.
        Choose an external engine under Search service when you need a separate vector database.
      </Alert>}
      {showRetrievalSettings && loadedDraft && <Box component="section" aria-label="Answers and knowledge sources">
        <Stack spacing={2.5}>
          <KnowledgeRetrievalSettings value={formState.knowledgeRetrieval} vectorStrategy={formState.vectorStrategy}
            brainId={selectedDeploymentId}
            targetProfileId={brainWorkspace?.targetProfileId}
            inheritedMaxResults={isRecord(loadedDraft.promptConfig) && typeof loadedDraft.promptConfig.ragMaxDocumentsUsedForContext === 'number' ? loadedDraft.promptConfig.ragMaxDocumentsUsedForContext : undefined}
            inheritedMaxContextCharacters={isRecord(loadedDraft.promptConfig) && typeof loadedDraft.promptConfig.ragMaxContextChars === 'number' ? loadedDraft.promptConfig.ragMaxContextChars : undefined}
            disabled={!canEdit || saveMutation.isPending} onChange={value => handleFieldChange('knowledgeRetrieval', value)} />
          <Divider />
          {retrievalControl('ragCooperationMode')}
          <Typography variant="body2" color="text.secondary">
            {formState.ragCooperationMode === 'PARALLEL_ACTIONS_AND_RAG'
              ? 'Read-tool resolution also requests authorized knowledge search. Context-only replies can still use the conversation.'
              : formState.ragCooperationMode === 'NONE'
                ? 'Automatic read-tool/knowledge cooperation is off. This is not a global switch disabling knowledge retrieval.'
                : formState.ragCooperationMode === 'RAG_IF_ACTIONS_INSUFFICIENT'
                  ? 'The AI uses read results and searches approved knowledge when more context is needed.'
                  : 'No local cooperation override is selected. The runtime supplies the inherited policy.'}
          </Typography>
          <Grid container spacing={2} sx={{ width: '100%', m: '0 !important', '& > .MuiGrid-item': { pl: '0 !important' } }}>
            <Grid item xs={12} md={6} sx={{ pr: { md: 2 } }}>{retrievalControl('retrievalFanoutEnabled')}</Grid>
            <Grid item xs={12} md={6}>{retrievalControl('retrievalMaxSpaces')}</Grid>
          </Grid>
          <ConfigurationDetails label="Advanced read planning & context limits">
            <Grid container spacing={2}>
              {(['readPlanningMode', 'readMaxIterations', 'readMaxPlannerContextChars', 'readMaxActionEvidenceChars',
                'readMaxActionEvidenceItems', 'retrievalSourceSelectionRequired', 'retrievalKnowledgeOverviewEnabled'] as RetrievalFormKey[])
                .map(key => <Grid item key={key} xs={12} md={6}>{retrievalControl(key)}</Grid>)}
            </Grid>
          </ConfigurationDetails>
          {formState.semanticRecoveryMissingVectorSpace === 'BOUNDED_ALLOWED_FAN_OUT'
            && (formState.retrievalFanoutEnabled !== 'true' || !formState.retrievalMaxSpaces.trim())
            && <Alert severity="warning">The selected recovery policy needs multi-source search explicitly enabled with a source limit of 1-12. Review these settings before publishing.</Alert>}
          <Typography variant="caption" color="text.secondary">Saved to the shared draft only. Review, publish and apply in Updates to change a running Brain. No reindexing is needed for these settings.</Typography>
        </Stack>
      </Box>}

      {!scoped ? <ConfigurationDetails label="Draft & access">
          <Stack spacing={2}>
            <Box>
              <Typography variant="h6">{deploymentTerm.singular} workspace</Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                Provider profile changes follow the {deploymentTerm.lowercase} selected in the shared workspace header.
              </Typography>
            </Box>

            {workspace ? (
              <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                <Chip label={workspace.deployment.name} variant="outlined" />
                <Chip label={workspace.deployment.environment} variant="outlined" />
                <Chip label={workspace.deployment.status} color="primary" />
                <Chip label={workspace.template.name} variant="outlined" />
              </Stack>
            ) : null}
            {!canEdit && workspace ? (
              <Alert severity="info">
                Saving provider config requires {deploymentTerm.lowercase} editor access or higher.
              </Alert>
            ) : null}

            {draftQuery.data ? (
              <Stack direction="row" spacing={1} flexWrap="wrap">
                <Chip label={`Draft: ${draftQuery.data.id}`} variant="outlined" />
                <Chip label={`Revision ${draftQuery.data.revisionNumber}`} variant="outlined" />
                <Chip label={draftQuery.data.status} color="primary" />
              </Stack>
            ) : null}
          </Stack>
      </ConfigurationDetails> : null}

      {scoped && !canEdit ? <Alert severity="info">Read-only access. Saving requires Brain editor permission.</Alert> : null}
      {scoped && view === 'models' ? <Tabs value={modelView} onChange={(_event, value) => setModelView(value)}
        variant="scrollable" scrollButtons="auto" aria-label="AI model views">
        <Tab value="models" label="Models & fallback" />
        <Tab value="routing" label="Purpose overrides" />
      </Tabs> : null}
      {scoped && view === 'technical-files' && !technicalSection ? <Tabs value={technicalView} onChange={(_event, value) => setTechnicalView(value)}
        variant="scrollable" scrollButtons="auto" aria-label="Provider technical views">
        <Tab value="wiring" label="Runtime wiring" disabled={rawDirty || saveMutation.isPending} />
        <Tab value="providers" label="Provider parameters" disabled={rawDirty || saveMutation.isPending} />
        <Tab value="recovery" label="Recovery policy" disabled={rawDirty || saveMutation.isPending} />
        <Tab value="readiness" label="Provider checks" disabled={rawDirty || saveMutation.isPending} />
        <Tab value="json" label="Provider JSON" disabled={structuredDirty || saveMutation.isPending} />
      </Tabs> : null}

      {showRaw && loadedDraft ? <TextField label="Provider configuration JSON" multiline minRows={12} maxRows={24} fullWidth
        value={rawProviderValue ?? JSON.stringify(loadedDraft.providerConfig, null, 2)}
        onChange={(event) => { if (canEdit && !saveMutation.isPending) { setRawProviderValue(event.target.value); saveMutation.reset() } }}
        error={Boolean(rawProvider.error)} helperText={rawProvider.error}
        InputProps={{ readOnly: !canEdit || saveMutation.isPending, sx: { fontFamily: 'monospace', fontSize: 13 } }} /> : null}
      {showRaw && draftQuery.isError ? <Alert severity="error">{draftQuery.error.message}</Alert> : null}
      {showRaw && draftQuery.isLoading ? <Typography color="text.secondary">Loading provider configuration...</Typography> : null}

      {showReadiness ? <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
        <CardContent>
          <Stack spacing={2}>
            <Box>
              <Typography variant="h6">Provider readiness</Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                These checks run from the saved {deploymentTerm.lowercase} draft. Save changes before treating validation,
                secret readiness, or vendor probes as authoritative.
              </Typography>
            </Box>

            {draftDirty ? (
              <Alert severity="info">
                Provider checks below still reflect the saved draft. Save the current browser edits to re-evaluate
                provider validation and secret readiness.
              </Alert>
            ) : null}

            <Grid container spacing={2}>
              <Grid item xs={12} md={6}>
                <Stack spacing={1.5}>
                  <Box sx={{ display: 'flex', justifyContent: 'space-between', gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                    <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>
                      Saved draft validation
                    </Typography>
                    {validationQuery.data ? (
                      <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                        <Chip
                          label={validationQuery.data.publishReady ? 'Publish ready' : 'Blocked'}
                          color={validationQuery.data.publishReady ? 'success' : 'error'}
                          size="small"
                        />
                        <Chip label={`${validationQuery.data.errorCount} errors`} size="small" variant="outlined" />
                        <Chip label={`${validationQuery.data.warningCount} warnings`} size="small" variant="outlined" />
                      </Stack>
                    ) : null}
                  </Box>
                  {validationQuery.isLoading ? (
                    <Typography color="text.secondary">Checking saved provider config…</Typography>
                  ) : validationQuery.isError ? (
                    <Alert severity="error">
                      {validationQuery.error instanceof Error
                        ? validationQuery.error.message
                        : `Failed to validate the saved ${deploymentTerm.lowercase} draft`}
                    </Alert>
                  ) : providerValidationIssues.length > 0 ? (
                    <List dense disablePadding>
                      {providerValidationIssues.map((issue) => (
                        <ListItem key={`${issue.code}-${issue.path}`} disableGutters>
                          <ListItemText
                            primary={issue.message}
                            secondary={`${issue.code} · ${issue.path}`}
                          />
                        </ListItem>
                      ))}
                    </List>
                  ) : validationQuery.data ? (
                    <Alert severity="success">
                      No provider-specific validation blockers were found in the saved {deploymentTerm.lowercase} draft.
                    </Alert>
                  ) : <Typography color="text.secondary">Provider validation is not available yet.</Typography>}
                </Stack>
              </Grid>

              <Grid item xs={12} md={6}>
                <Stack spacing={1.5}>
                  <Box sx={{ display: 'flex', justifyContent: 'space-between', gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                    <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>
                      Secret readiness
                    </Typography>
                    {secretUsageQuery.data ? (
                      <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                        <Chip label={`${providerSecrets.length} provider secret reference${providerSecrets.length === 1 ? '' : 's'}`} size="small" variant="outlined" />
                        <Chip
                          label={`${providerSecrets.filter((secret) => secret.required && !secret.present).length} required missing`}
                          size="small"
                          color={providerSecrets.some((secret) => secret.required && !secret.present) ? 'error' : 'success'}
                        />
                      </Stack>
                    ) : null}
                  </Box>
                  {secretUsageQuery.isLoading ? (
                    <Typography color="text.secondary">Checking provider secret usage…</Typography>
                  ) : secretUsageQuery.isError ? (
                    <Alert severity="error">
                      {secretUsageQuery.error instanceof Error
                        ? secretUsageQuery.error.message
                        : 'Failed to load provider secret readiness'}
                    </Alert>
                  ) : providerOverrideIssues.length > 0 ? (
                    <Stack spacing={1.25}>
                      <Alert severity="warning">
                        One or more provider credentials need {deploymentTerm.lowercase} override attention. Review
                        <code> Security </code>
                        and update the {deploymentTerm.lowercase} provider override bindings before the next apply or probe run.
                      </Alert>
                      <List dense disablePadding>
                        {providerOverrideIssues.map(({ secret, message }) => (
                          <ListItem key={`${secret.secretName}-override-issue`} disableGutters>
                            <ListItemText
                              primary={secret.displayName}
                              secondary={message}
                            />
                          </ListItem>
                        ))}
                      </List>
                      <List dense disablePadding>
                        {providerSecrets.map((secret) => (
                          <ListItem key={secret.secretName} disableGutters>
                            <ListItemText
                              primary={secret.displayName}
                              secondary={[
                                secret.status,
                                secret.secretPurpose ?? 'No override purpose',
                                secret.usedByServices.join(', '),
                                describeEffectiveResolution(secret.effectiveResolution),
                              ].join(' · ')}
                            />
                          </ListItem>
                        ))}
                      </List>
                    </Stack>
                  ) : providerSecrets.length > 0 ? (
                    <List dense disablePadding>
                      {providerSecrets.map((secret) => (
                        <ListItem key={secret.secretName} disableGutters>
                          <ListItemText
                            primary={secret.displayName}
                            secondary={[
                              secret.status,
                              secret.secretPurpose ?? 'No override purpose',
                              secret.usedByServices.join(', '),
                              describeEffectiveResolution(secret.effectiveResolution),
                            ].join(' · ')}
                          />
                        </ListItem>
                      ))}
                    </List>
                  ) : (
                    <Alert severity="info">
                      The current provider stack does not add any managed platform secret dependencies beyond the standard {deploymentTerm.lowercase} defaults.
                    </Alert>
                  )}
                </Stack>
              </Grid>
            </Grid>

            <Divider />

            <Stack spacing={1.5}>
              <Box sx={{ display: 'flex', justifyContent: 'space-between', gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                <Box>
                  <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>
                    External vendor probes
                  </Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    Run on-demand probes for the saved draft to verify Pinecone, Qdrant, Weaviate, or Milvus reachability before apply.
                  </Typography>
                </Box>
                <Button
                  variant="outlined"
                  onClick={handleRunVendorProbes}
                  disabled={!selectedDeploymentId || connectivityMutation.isPending}
                >
                  {connectivityMutation.isPending
                    ? 'Running probes…'
                    : draftDirty && canEdit
                      ? 'Probe current edits'
                      : 'Run vendor probes'}
                </Button>
              </Box>
              {draftDirty && canEdit ? (
                <Typography variant="body2" color="text.secondary">
                  Unsaved provider edits are present. Probing will use the current browser buffer without saving the draft first.
                </Typography>
              ) : null}

              {(
                connectivityMutation.data?.managedVectorProvisioningEnabled
                || managedVectorDraftSummary.enabled
              ) ? (
                <Alert severity="info">
                  <Typography variant="body2" sx={{ fontWeight: 700 }}>
                    {
                      connectivityMutation.data?.managedVectorSummaryMessage
                      ?? managedVectorDraftSummary.message
                    }
                  </Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    Mode: {
                      connectivityMutation.data?.managedVectorProvisioningMode
                      ?? managedVectorDraftSummary.mode
                    }
                  </Typography>
                  {(
                    connectivityMutation.data?.managedVectorTargets.length
                    ?? managedVectorDraftSummary.targets.length
                  ) > 0 ? (
                    <List dense disablePadding sx={{ mt: 0.5 }}>
                      {(connectivityMutation.data?.managedVectorTargets ?? managedVectorDraftSummary.targets).map((target) => (
                        <ListItem key={target} disableGutters>
                          <ListItemText primary={target} />
                        </ListItem>
                      ))}
                    </List>
                  ) : null}
                </Alert>
              ) : (
                <Typography variant="body2" color="text.secondary">
                  {managedVectorDraftSummary.message}
                </Typography>
              )}

              {connectivityMutation.isError ? (
                <Alert severity="error">
                  {connectivityMutation.error instanceof Error
                    ? connectivityMutation.error.message
                    : 'Failed to run provider connectivity probes'}
                </Alert>
              ) : null}

              {connectivityMutation.data ? (
                <Stack spacing={1.25}>
                  <Alert severity={
                    connectivityMutation.data.probes.some((probe) => probe.status === 'FAILED' || probe.status === 'BLOCKED')
                      ? 'warning'
                      : 'success'
                  }>
                    {connectivityMutation.data.summaryMessage}
                  </Alert>
                  {connectivityMutation.data.effectiveSecretResolutions.length > 0 ? (
                    <List dense disablePadding>
                      {connectivityMutation.data.effectiveSecretResolutions.map((resolution) => (
                        <ListItem key={resolution.secretPurpose} disableGutters>
                          <ListItemText
                            primary={resolution.displayName}
                            secondary={describeEffectiveResolution(resolution)}
                          />
                        </ListItem>
                      ))}
                    </List>
                  ) : null}
                  <List dense disablePadding>
                    {connectivityMutation.data.probes.map((probe) => (
                      <ListItem key={probe.key} disableGutters>
                        <ListItemText
                          primary={(
                            <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                              <Typography variant="body2" sx={{ fontWeight: 700 }}>
                                {probe.label}
                              </Typography>
                              <Chip label={probe.status} size="small" color={chipColorForStatus(probe.status)} />
                            </Stack>
                          )}
                          secondary={`${probe.endpoint || 'No endpoint'} · ${probe.message}`}
                        />
                      </ListItem>
                    ))}
                  </List>
                </Stack>
              ) : (
                <Typography variant="body2" color="text.secondary">
                  No vendor probes have been run yet for this saved draft.
                </Typography>
              )}
            </Stack>
          </Stack>
        </CardContent>
      </Card> : null}

      {selectedDeploymentId && !configurationOnly ? (
        <DeploymentProviderOperationsPanel deploymentId={selectedDeploymentId} />
      ) : null}

      {selectedDeploymentId && (!scoped || (!showReadiness && !showRaw)) ? (
        <Grid container spacing={2.5}>
          <Grid item xs={12} lg={scoped ? 12 : 7}>
            <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
              <CardContent>
                <Stack spacing={2.5}>
                  {!scoped ? <Box>
                    <Typography variant="h6">Structured provider settings</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                      Platform-managed {deploymentTerm.pluralLowercase} now expose the full provider and vector matrix supported by the
                      framework on this branch. Secrets stay in the secret workspace; {deploymentTerm.lowercase}-specific non-secret
                      settings stay here.
                    </Typography>
                  </Box> : null}

                  {draftQuery.isLoading ? (
                    <Typography color="text.secondary">Loading provider config...</Typography>
                  ) : draftQuery.isError ? (
                    <Alert severity="error">
                      {draftQuery.error instanceof Error
                        ? draftQuery.error.message
                        : 'Failed to load provider config'}
                    </Alert>
                  ) : loadedDraft ? (
                    <>
                      {showVectorConnection && secretUsageQuery.isSuccess && providerSetupGuides.length > 0 ? (
                        <ConfigurationDetails label="Provider setup">
                        <Stack spacing={1.25}>
                          {providerSetupGuides.map((guide) => (
                            <Alert key={guide.key} severity={guide.severity}>
                              <Typography variant="body2" sx={{ fontWeight: 700 }}>
                                {guide.title}
                              </Typography>
                              <List dense disablePadding sx={{ mt: 0.5 }}>
                                {guide.lines.map((line) => (
                                  <ListItem key={line} disableGutters>
                                    <ListItemText primary={line} />
                                  </ListItem>
                                ))}
                              </List>
                            </Alert>
                          ))}
                        </Stack>
                        </ConfigurationDetails>
                      ) : null}

                      <Box component="fieldset" disabled={!canEdit || saveMutation.isPending}
                        sx={{ border: 0, p: 0, pt: scoped ? 1 : 0, m: 0, minWidth: 0 }}>
                      <Grid container spacing={2}>
                        {showModels ? <>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label="LLM provider"
                            value={formState.llmProvider}
                            onChange={(event) => handleFieldChange('llmProvider', event.target.value)}
                            helperText="Managed runtime supports OpenAI, Azure OpenAI, Anthropic, Cohere, and Gemini."
                          >
                            <MenuItem value="openai">OpenAI</MenuItem>
                            <MenuItem value="azure">Azure OpenAI</MenuItem>
                            <MenuItem value="anthropic">Anthropic</MenuItem>
                            <MenuItem value="cohere">Cohere</MenuItem>
                            <MenuItem value="gemini">Gemini</MenuItem>
                          </TextField>
                        </Grid>
                        </> : null}
                        {showSearchEmbedding ? <>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label="Embedding provider"
                            value={formState.embeddingProvider}
                            onChange={(event) => handleFieldChange('embeddingProvider', event.target.value)}
                            helperText={`ONNX runs locally. Remote providers use platform-managed secrets and ${deploymentTerm.lowercase}-scoped connection settings.`}
                          >
                            <MenuItem value="openai">OpenAI</MenuItem>
                            <MenuItem value="azure">Azure OpenAI</MenuItem>
                            <MenuItem value="cohere">Cohere</MenuItem>
                            <MenuItem value="gemini">Gemini</MenuItem>
                            <MenuItem value="onnx">ONNX</MenuItem>
                          </TextField>
                        </Grid>
                        </> : null}
                        {showSearchEngine ? <>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label={focusedSearch ? 'Search engine' : 'Vector strategy'}
                            value={formState.vectorStrategy}
                            onChange={(event) => handleFieldChange('vectorStrategy', event.target.value)}
                            helperText="Choose local Lucene/Memory or an external managed vector backend."
                          >
                            <MenuItem value="lucene">Lucene</MenuItem>
                            <MenuItem value="memory">Memory</MenuItem>
                            <MenuItem value="qdrant">Qdrant</MenuItem>
                            <MenuItem value="pinecone">Pinecone</MenuItem>
                            <MenuItem value="weaviate">Weaviate</MenuItem>
                            <MenuItem value="milvus">Milvus</MenuItem>
                          </TextField>
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label={focusedSearch ? 'Hosting' : 'Vector provisioning mode'}
                            value={formState.vectorProvisioningMode}
                            onChange={(event) => handleFieldChange('vectorProvisioningMode', event.target.value)}
                            helperText={provisioningModeGuidance(formState.vectorStrategy, formState.vectorProvisioningMode)}
                          >
                            {vectorProvisioningOptions(formState.vectorStrategy).map((option) => (
                              <MenuItem key={option.value} value={option.value}>
                                {option.label}
                              </MenuItem>
                            ))}
                          </TextField>
                        </Grid>
                        <Grid item xs={12}>
                          <Alert severity={provisioningCapabilityMessage(formState.vectorStrategy).severity}>
                            {provisioningCapabilityMessage(formState.vectorStrategy).message}
                          </Alert>
                        </Grid>
                        </> : null}
                        {showSearchIsolation ? <>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label={focusedSearch ? 'Data isolation' : 'Vector storage posture'}
                            value={formState.vectorStoragePosture}
                            onChange={(event) => handleFieldChange('vectorStoragePosture', event.target.value)}
                            helperText={vectorStoragePostureGuidance(
                              formState.vectorStrategy,
                              formState.vectorProvisioningMode,
                              formState.vectorStoragePosture,
                            )}
                          >
                            {vectorStoragePostureOptions(formState.vectorStrategy, formState.vectorProvisioningMode).map((option) => (
                              <MenuItem key={option.value} value={option.value}>
                                {option.label}
                              </MenuItem>
                            ))}
                          </TextField>
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label={focusedSearch ? 'Customer workspace' : 'Tenant binding'}
                            value={selectedDeploymentSummary?.binding
                              ? `${selectedDeploymentSummary.binding.customerName} / ${selectedDeploymentSummary.binding.tenantName}`
                              : 'No tenant binding'}
                            InputProps={{ readOnly: true }}
                            helperText={`Shared posture depends on the ${deploymentTerm.lowercase}’s customer and tenant binding. The platform derives scoped provider handles from that binding when overrides are blank.`}
                          />
                        </Grid>
                        {sharedVectorHandlePreview ? (
                          <Grid item xs={12}>
                            <Alert severity={sharedVectorHandlePreview.severity}>
                              <Typography variant="body2" sx={{ fontWeight: 700 }}>
                                {sharedVectorHandlePreview.title}
                              </Typography>
                              <List dense disablePadding sx={{ mt: 0.5 }}>
                                {sharedVectorHandlePreview.lines.map((line) => (
                                  <ListItem key={line} disableGutters>
                                    <ListItemText primary={line} />
                                  </ListItem>
                                ))}
                              </List>
                            </Alert>
                          </Grid>
                        ) : null}
                        </> : null}
                        {showWiring ? <>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label="Runtime profile"
                            value={formState.runtimeProfile}
                            onChange={(event) => handleFieldChange('runtimeProfile', event.target.value)}
                            helperText={`Use runtime-managed for secure platform-driven ${deploymentTerm.pluralLowercase}. runtime-dev remains explicit dev-only.`}
                          >
                            <MenuItem value="runtime-managed">runtime-managed</MenuItem>
                            <MenuItem value="runtime-dev">runtime-dev</MenuItem>
                          </TextField>
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label="Connector profile"
                            value={formState.connectorProfile}
                            onChange={(event) => handleFieldChange('connectorProfile', event.target.value)}
                            helperText="connector-hosted exposes runtime proxy surfaces from the REST connector."
                          >
                            <MenuItem value="connector-hosted">connector-hosted</MenuItem>
                            <MenuItem value="connector-passive">connector-passive</MenuItem>
                          </TextField>
                        </Grid>
                        <Grid item xs={12}>
                          <TextField select fullWidth disabled={!canEdit || saveMutation.isPending}
                            label="Connector placement" value={formState.connectorPlacement}
                            onChange={(event) => handleFieldChange('connectorPlacement', event.target.value)}
                            helperText={formState.connectorPlacement === 'EMBEDDED'
                              ? 'Shares the Brain process and credentials. Requires a compatible image and a new, approved destination.'
                              : 'Independent process. Customer-hosted bundles can run the connector on a separate server over private HTTPS.'}
                          >
                            <MenuItem value="SEPARATE">Separate container or on-premises host</MenuItem>
                            <MenuItem value="EMBEDDED">Embedded in this Brain</MenuItem>
                          </TextField>
                        </Grid>
                        </> : null}
                        {showLlmConfiguration ? <>
                        <Grid item xs={12}>
                          <FormControlLabel
                            control={(
                              <Checkbox disabled={!canEdit || saveMutation.isPending}
                                checked={formState.enableFallback}
                                onChange={(event) => handleFieldChange('enableFallback', event.target.checked)}
                              />
                            )}
                            label="Enable provider fallback when the preferred LLM or embedding provider fails"
                          />
                        </Grid>
                        </> : null}
                        {showModelRouting ? <>
                        <Grid item xs={12}>
                          <Divider textAlign="left">Purpose-specific LLM routing</Divider>
                        </Grid>
                        <Grid item xs={12} md={4}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label="Orchestration provider override"
                            value={formState.orchestrationLlmProvider}
                            onChange={(event) => handleFieldChange('orchestrationLlmProvider', event.target.value)}
                            helperText="Optional. Leave blank to use the primary LLM provider."
                          >
                            <MenuItem value="">Use primary provider</MenuItem>
                            <MenuItem value="openai">OpenAI</MenuItem>
                            <MenuItem value="azure">Azure OpenAI</MenuItem>
                            <MenuItem value="anthropic">Anthropic</MenuItem>
                            <MenuItem value="cohere">Cohere</MenuItem>
                            <MenuItem value="gemini">Gemini</MenuItem>
                          </TextField>
                        </Grid>
                        <Grid item xs={12} md={4}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Orchestration model override"
                            value={formState.orchestrationModel}
                            onChange={(event) => handleFieldChange('orchestrationModel', event.target.value)}
                            helperText="Optional. Used only for orchestration requests."
                          />
                        </Grid>
                        <Grid item xs={12} md={4}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Orchestration temperature"
                            value={formState.orchestrationTemperature}
                            onChange={(event) => handleFieldChange('orchestrationTemperature', event.target.value)}
                            helperText="Optional. 0.0 to 2.0."
                          />
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Orchestration max tokens"
                            value={formState.orchestrationMaxTokens}
                            onChange={(event) => handleFieldChange('orchestrationMaxTokens', event.target.value)}
                            helperText="Optional request cap for orchestration."
                          />
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Orchestration timeout (s)"
                            value={formState.orchestrationTimeout}
                            onChange={(event) => handleFieldChange('orchestrationTimeout', event.target.value)}
                            helperText="Optional request timeout for orchestration."
                          />
                        </Grid>
                        </> : null}
                        {showRecovery ? <>
                        <Grid item xs={12}>
                          <Divider textAlign="left">Semantic recovery policy</Divider>
                        </Grid>
                        <Grid item xs={12}>
                          <Alert severity="info">
                            Internal planning is repaired without asking your users for technical details. When repairs
                            stop, the assistant answers from available context and chat history. Access checks,
                            confirmations and provider spending limits still apply. Publish and update a compatible runtime
                            before these draft settings take effect. Changing these repair limits does not require
                            reindexing your knowledge.
                          </Alert>
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending} fullWidth required type="number"
                            label="Maximum repair rounds" value={formState.decisionRecoveryMaxRepairRounds}
                            onChange={(event) => handleFieldChange('decisionRecoveryMaxRepairRounds', event.target.value)}
                            inputProps={{ min: 0, max: 10, step: 1 }}
                            helperText="Up to 0-10 corrections shared across this request, subject to extraction and provider limits. A final context-answer attempt is separate. More rounds can increase latency and cost." />
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending} fullWidth required type="number"
                            label="Repair admission window (ms)" value={formState.decisionRecoveryRepairAdmissionTimeoutMs}
                            onChange={(event) => handleFieldChange('decisionRecoveryRepairAdmissionTimeoutMs', event.target.value)}
                            inputProps={{ min: 1000, max: 300000, step: 1000 }}
                            helperText="Stop starting new repairs after this window. In-flight calls retain their provider timeout; the final context-answer attempt remains available." />
                        </Grid>
                        {SEMANTIC_RECOVERY_FIELDS.map((field) => (
                          <Grid item xs={12} md={field.key === 'semanticRecoveryMissingTarget' ? 12 : 6} key={field.key}>
                            <TextField disabled={!canEdit || saveMutation.isPending}
                              select
                              fullWidth
                              label={field.label}
                              value={formState[field.key]}
                              onChange={(event) => handleFieldChange(field.key, event.target.value)}
                              helperText={field.helperText}
                            >
                              {field.options.map((option) => (
                                <MenuItem key={option.value} value={option.value}>
                                  {option.label}
                                </MenuItem>
                              ))}
                            </TextField>
                          </Grid>
                        ))}
                        </> : null}
                        {showModelRouting ? <>
                        <Grid item xs={12}>
                          <Divider textAlign="left">Answer generation routing</Divider>
                        </Grid>
                        <Grid item xs={12} md={4}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            select
                            fullWidth
                            label="Generation provider override"
                            value={formState.generationLlmProvider}
                            onChange={(event) => handleFieldChange('generationLlmProvider', event.target.value)}
                            helperText="Optional. Leave blank to use the primary LLM provider."
                          >
                            <MenuItem value="">Use primary provider</MenuItem>
                            <MenuItem value="openai">OpenAI</MenuItem>
                            <MenuItem value="azure">Azure OpenAI</MenuItem>
                            <MenuItem value="anthropic">Anthropic</MenuItem>
                            <MenuItem value="cohere">Cohere</MenuItem>
                            <MenuItem value="gemini">Gemini</MenuItem>
                          </TextField>
                        </Grid>
                        <Grid item xs={12} md={4}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Generation model override"
                            value={formState.generationModel}
                            onChange={(event) => handleFieldChange('generationModel', event.target.value)}
                            helperText="Optional. Used for answer generation requests."
                          />
                        </Grid>
                        <Grid item xs={12} md={4}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Generation temperature"
                            value={formState.generationTemperature}
                            onChange={(event) => handleFieldChange('generationTemperature', event.target.value)}
                            helperText="Optional. 0.0 to 2.0."
                          />
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Generation max tokens"
                            value={formState.generationMaxTokens}
                            onChange={(event) => handleFieldChange('generationMaxTokens', event.target.value)}
                            helperText="Optional request cap for answer generation."
                          />
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField disabled={!canEdit || saveMutation.isPending}
                            fullWidth
                            label="Generation timeout (s)"
                            value={formState.generationTimeout}
                            onChange={(event) => handleFieldChange('generationTimeout', event.target.value)}
                            helperText="Optional request timeout for generation."
                          />
                        </Grid>
                        </> : null}

                        {usesOpenAiProvider ? (
                          <>
                            {showProviderConnections ? <>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.openaiValidateOnStartup}
                                    onChange={(event) => handleFieldChange('openaiValidateOnStartup', event.target.checked)}
                                  />
                                )}
                                label="Validate OpenAI provider on runtime startup"
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="OpenAI base URL"
                                value={formState.openaiBaseUrl}
                                onChange={(event) => handleFieldChange('openaiBaseUrl', event.target.value)}
                                helperText="Optional. Use for private gateways or OpenAI-compatible routed endpoints."
                              />
                            </Grid>
                            </> : null}
                            {showLlmConfiguration && selectedLlmProviderSet.has('openai') ? (
                              <Grid item xs={12} md={6}>
                                <TextField disabled={!canEdit || saveMutation.isPending}
                                  fullWidth
                                  label="OpenAI LLM model"
                                  value={formState.openaiModel}
                                  onChange={(event) => handleFieldChange('openaiModel', event.target.value)}
                                  helperText="Optional override. Defaults to gpt-4o-mini."
                                />
                              </Grid>
                            ) : null}
                            {showEmbeddingConfiguration && formState.embeddingProvider === 'openai' ? (
                              <>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="OpenAI embedding model"
                                    value={formState.openaiEmbeddingModel}
                                    onChange={(event) => handleFieldChange('openaiEmbeddingModel', event.target.value)}
                                    helperText="Optional override. Defaults to text-embedding-3-small."
                                  />
                                </Grid>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="OpenAI embedding dimensions"
                                    value={formState.openaiEmbeddingDimensions}
                                    onChange={(event) => handleFieldChange('openaiEmbeddingDimensions', event.target.value)}
                                    helperText="Optional override. Useful when reducing text-embedding-3 dimensions."
                                  />
                                </Grid>
                              </>
                            ) : null}
                            {showProviderParameters && selectedLlmProviderSet.has('openai') ? (
                              <>
                                <Grid item xs={12} md={3}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="OpenAI max tokens"
                                    value={formState.openaiMaxTokens}
                                    onChange={(event) => handleFieldChange('openaiMaxTokens', event.target.value)}
                                    helperText="Optional default token cap."
                                  />
                                </Grid>
                                <Grid item xs={12} md={3}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="OpenAI temperature"
                                    value={formState.openaiTemperature}
                                    onChange={(event) => handleFieldChange('openaiTemperature', event.target.value)}
                                    helperText="Optional. 0.0 to 2.0."
                                  />
                                </Grid>
                                <Grid item xs={12} md={3}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="OpenAI timeout (s)"
                                    value={formState.openaiTimeout}
                                    onChange={(event) => handleFieldChange('openaiTimeout', event.target.value)}
                                    helperText="Optional request timeout."
                                  />
                                </Grid>
                                <Grid item xs={12} md={3}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="OpenAI priority"
                                    value={formState.openaiPriority}
                                    onChange={(event) => handleFieldChange('openaiPriority', event.target.value)}
                                    helperText="Optional provider priority."
                                  />
                                </Grid>
                              </>
                            ) : null}
                          </>
                        ) : null}

                        {usesAnthropicProvider ? (
                          <>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Anthropic model"
                                value={formState.anthropicModel}
                                onChange={(event) => handleFieldChange('anthropicModel', event.target.value)}
                                helperText="Optional override. Defaults to claude-3-haiku-20240307."
                              />
                            </Grid>
                            {showProviderParameters ? <>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Anthropic base URL"
                                value={formState.anthropicBaseUrl}
                                onChange={(event) => handleFieldChange('anthropicBaseUrl', event.target.value)}
                                helperText="Optional. Use for private routing or regional gateways."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Anthropic max tokens"
                                value={formState.anthropicMaxTokens}
                                onChange={(event) => handleFieldChange('anthropicMaxTokens', event.target.value)}
                                helperText="Optional default token cap."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Anthropic temperature"
                                value={formState.anthropicTemperature}
                                onChange={(event) => handleFieldChange('anthropicTemperature', event.target.value)}
                                helperText="Optional. 0.0 to 2.0."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Anthropic timeout (s)"
                                value={formState.anthropicTimeout}
                                onChange={(event) => handleFieldChange('anthropicTimeout', event.target.value)}
                                helperText="Optional request timeout."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Anthropic priority"
                                value={formState.anthropicPriority}
                                onChange={(event) => handleFieldChange('anthropicPriority', event.target.value)}
                                helperText="Optional provider priority."
                              />
                            </Grid>
                            </> : null}
                          </>
                        ) : null}

                        {usesAzureProvider ? (
                          <>
                            {showProviderConnections ? <>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.azureValidateOnStartup}
                                    onChange={(event) => handleFieldChange('azureValidateOnStartup', event.target.checked)}
                                  />
                                )}
                                label="Validate Azure provider on runtime startup"
                              />
                            </Grid>
                            <Grid item xs={12} md={8}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Azure endpoint"
                                value={formState.azureEndpoint}
                                onChange={(event) => handleFieldChange('azureEndpoint', event.target.value)}
                                helperText="Required. Example: https://your-resource.openai.azure.com"
                              />
                            </Grid>
                            <Grid item xs={12} md={4}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Azure API version"
                                value={formState.azureApiVersion}
                                onChange={(event) => handleFieldChange('azureApiVersion', event.target.value)}
                                helperText="Default 2024-02-15-preview"
                              />
                            </Grid>
                            </> : null}
                            {showLlmConfiguration && selectedLlmProviderSet.has('azure') ? (
                              <Grid item xs={12} md={6}>
                                <TextField disabled={!canEdit || saveMutation.isPending}
                                  fullWidth
                                  label="Azure LLM deployment"
                                  value={formState.azureDeploymentName}
                                  onChange={(event) => handleFieldChange('azureDeploymentName', event.target.value)}
                                  helperText="Required. Customer-defined Azure deployment name."
                                />
                              </Grid>
                            ) : null}
                            {showEmbeddingConfiguration && formState.embeddingProvider === 'azure' ? (
                              <Grid item xs={12} md={6}>
                                <TextField disabled={!canEdit || saveMutation.isPending}
                                  fullWidth
                                  label="Azure embedding deployment"
                                  value={formState.azureEmbeddingDeploymentName}
                                  onChange={(event) => handleFieldChange('azureEmbeddingDeploymentName', event.target.value)}
                                  helperText="Required. Customer-defined Azure embedding deployment."
                                />
                              </Grid>
                            ) : null}
                            {showProviderConnections ? <>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Azure timeout (s)"
                                value={formState.azureTimeout}
                                onChange={(event) => handleFieldChange('azureTimeout', event.target.value)}
                                helperText="Optional request timeout."
                              />
                            </Grid>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Azure priority"
                                value={formState.azurePriority}
                                onChange={(event) => handleFieldChange('azurePriority', event.target.value)}
                                helperText="Optional provider priority."
                              />
                            </Grid>
                            </> : null}
                          </>
                        ) : null}

                        {usesCohereProvider ? (
                          <>
                            {showProviderConnections ? <>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.cohereValidateOnStartup}
                                    onChange={(event) => handleFieldChange('cohereValidateOnStartup', event.target.checked)}
                                  />
                                )}
                                label="Validate Cohere provider on runtime startup"
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Cohere base URL"
                                value={formState.cohereBaseUrl}
                                onChange={(event) => handleFieldChange('cohereBaseUrl', event.target.value)}
                                helperText="Optional. Override when traffic must go through a private or regional gateway."
                              />
                            </Grid>
                            </> : null}
                            {showLlmConfiguration && (view === 'all' || showProviderDetails || selectedLlmProviderSet.has('cohere')) ? <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Cohere LLM model"
                                value={formState.cohereModel}
                                onChange={(event) => handleFieldChange('cohereModel', event.target.value)}
                                helperText="Optional override. Defaults to command-r7b-12-2024."
                              />
                            </Grid> : null}
                            {showEmbeddingConfiguration && formState.embeddingProvider === 'cohere' ? <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Cohere embedding model"
                                value={formState.cohereEmbeddingModel}
                                onChange={(event) => handleFieldChange('cohereEmbeddingModel', event.target.value)}
                                helperText="Optional override. Defaults to embed-english-v3.0."
                              />
                            </Grid> : null}
                            {showProviderParameters ? <>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Cohere max tokens"
                                value={formState.cohereMaxTokens}
                                onChange={(event) => handleFieldChange('cohereMaxTokens', event.target.value)}
                                helperText="Optional default token cap."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Cohere temperature"
                                value={formState.cohereTemperature}
                                onChange={(event) => handleFieldChange('cohereTemperature', event.target.value)}
                                helperText="Optional. 0.0 to 2.0."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Cohere timeout (s)"
                                value={formState.cohereTimeout}
                                onChange={(event) => handleFieldChange('cohereTimeout', event.target.value)}
                                helperText="Optional request timeout."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Cohere priority"
                                value={formState.coherePriority}
                                onChange={(event) => handleFieldChange('coherePriority', event.target.value)}
                                helperText="Optional provider priority."
                              />
                            </Grid>
                            </> : null}
                          </>
                        ) : null}

                        {usesGeminiProvider ? (
                          <>
                            {showProviderConnections ? <>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.geminiValidateOnStartup}
                                    onChange={(event) => handleFieldChange('geminiValidateOnStartup', event.target.checked)}
                                  />
                                )}
                                label="Validate Gemini provider on runtime startup"
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Gemini base URL"
                                value={formState.geminiBaseUrl}
                                onChange={(event) => handleFieldChange('geminiBaseUrl', event.target.value)}
                                helperText="Optional. Override when Gemini traffic must use a private or regional gateway."
                              />
                            </Grid>
                            </> : null}
                            {showLlmConfiguration && (view === 'all' || showProviderDetails || selectedLlmProviderSet.has('gemini')) ? <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Gemini LLM model"
                                value={formState.geminiModel}
                                onChange={(event) => handleFieldChange('geminiModel', event.target.value)}
                                helperText="Optional override. Defaults to gemini-1.5-flash."
                              />
                            </Grid> : null}
                            {showEmbeddingConfiguration && formState.embeddingProvider === 'gemini' ? <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Gemini embedding model"
                                value={formState.geminiEmbeddingModel}
                                onChange={(event) => handleFieldChange('geminiEmbeddingModel', event.target.value)}
                                helperText="Optional override. Defaults to gemini-embedding-2."
                              />
                            </Grid> : null}
                            {showProviderParameters ? <>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Gemini max tokens"
                                value={formState.geminiMaxTokens}
                                onChange={(event) => handleFieldChange('geminiMaxTokens', event.target.value)}
                                helperText="Optional default token cap."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Gemini temperature"
                                value={formState.geminiTemperature}
                                onChange={(event) => handleFieldChange('geminiTemperature', event.target.value)}
                                helperText="Optional. 0.0 to 2.0."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Gemini timeout (s)"
                                value={formState.geminiTimeout}
                                onChange={(event) => handleFieldChange('geminiTimeout', event.target.value)}
                                helperText="Optional request timeout."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Gemini priority"
                                value={formState.geminiPriority}
                                onChange={(event) => handleFieldChange('geminiPriority', event.target.value)}
                                helperText="Optional provider priority."
                              />
                            </Grid>
                            </> : null}
                          </>
                        ) : null}

                        {showEmbeddingConfiguration && formState.embeddingProvider === 'onnx' ? (
                          <>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="ONNX model alias"
                                value={formState.onnxModelAlias}
                                onChange={(event) => handleFieldChange('onnxModelAlias', event.target.value)}
                                helperText="Optional override. Defaults to all-MiniLM-L6-v2."
                              />
                            </Grid>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="ONNX max sequence length"
                                value={formState.onnxMaxSequenceLength}
                                onChange={(event) => handleFieldChange('onnxMaxSequenceLength', event.target.value)}
                                helperText="Default 512"
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="ONNX model path"
                                value={formState.onnxModelPath}
                                onChange={(event) => handleFieldChange('onnxModelPath', event.target.value)}
                                helperText="Optional. Override the bundled model path inside the runtime container."
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="ONNX tokenizer path"
                                value={formState.onnxTokenizerPath}
                                onChange={(event) => handleFieldChange('onnxTokenizerPath', event.target.value)}
                                helperText="Optional. Override the bundled tokenizer path inside the runtime container."
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.onnxUseGpu}
                                    onChange={(event) => handleFieldChange('onnxUseGpu', event.target.checked)}
                                  />
                                )}
                                label="Enable ONNX GPU acceleration"
                              />
                            </Grid>
                          </>
                        ) : null}

                        {showVectorConnection && formState.vectorStrategy === 'qdrant' ? (
                          <>
                            {formState.vectorProvisioningMode === 'PLATFORM_MANAGED' ? (
                              <>
                                <Grid item xs={12}>
                                  <Alert severity="info">
                                    Platform-managed Qdrant uses the formal Qdrant Cloud control plane. The platform will create or reuse a managed cluster, issue a {deploymentTerm.lowercase}-scoped database key, and wire the resolved endpoint back into runtime config.
                                  </Alert>
                                </Grid>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    select
                                    fullWidth
                                    label="Qdrant Cloud provider"
                                    value={formState.qdrantCloudProviderId}
                                    onChange={(event) => handleFieldChange('qdrantCloudProviderId', event.target.value)}
                                    helperText="Default aws"
                                  >
                                    <MenuItem value="aws">AWS</MenuItem>
                                    <MenuItem value="gcp">GCP</MenuItem>
                                    <MenuItem value="azure">Azure</MenuItem>
                                  </TextField>
                                </Grid>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Qdrant Cloud region"
                                    value={formState.qdrantCloudRegionId}
                                    onChange={(event) => handleFieldChange('qdrantCloudRegionId', event.target.value)}
                                    helperText="Required. Example: eu-west-1"
                                  />
                                </Grid>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Qdrant Cloud account ID"
                                    value={formState.qdrantCloudAccountId}
                                    onChange={(event) => handleFieldChange('qdrantCloudAccountId', event.target.value)}
                                    helperText="Optional. Leave blank to auto-resolve when the management key only exposes one account."
                                  />
                                </Grid>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Qdrant Cloud package ID"
                                    value={formState.qdrantCloudPackageId}
                                    onChange={(event) => handleFieldChange('qdrantCloudPackageId', event.target.value)}
                                    helperText="Optional. Leave blank to let the platform choose the cheapest active package."
                                  />
                                </Grid>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Qdrant cluster name override"
                                    value={formState.qdrantCloudClusterNameOverride}
                                    onChange={(event) => handleFieldChange('qdrantCloudClusterNameOverride', event.target.value)}
                                    helperText={`Optional. Otherwise the cluster name is derived from the ${deploymentTerm.lowercase} id.`}
                                  />
                                </Grid>
                              </>
                            ) : (
                              <>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Qdrant host"
                                    value={formState.qdrantHost}
                                    onChange={(event) => handleFieldChange('qdrantHost', event.target.value)}
                                    helperText="Required. Hostname, internal address, or full https:// cluster endpoint for the target Qdrant cluster."
                                  />
                                </Grid>
                                <Grid item xs={12} md={2}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Qdrant port"
                                    value={formState.qdrantPort}
                                    onChange={(event) => handleFieldChange('qdrantPort', event.target.value)}
                                    helperText="Default 6333"
                                  />
                                </Grid>
                                <Grid item xs={12} md={2}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Qdrant gRPC port"
                                    value={formState.qdrantGrpcPort}
                                    onChange={(event) => handleFieldChange('qdrantGrpcPort', event.target.value)}
                                    helperText="Default 6334"
                                  />
                                </Grid>
                              </>
                            )}
                            <Grid item xs={12} md={2}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Qdrant timeout (s)"
                                value={formState.qdrantTimeout}
                                onChange={(event) => handleFieldChange('qdrantTimeout', event.target.value)}
                                helperText="Optional request timeout."
                              />
                            </Grid>
                            <Grid item xs={12} md={10}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Qdrant collection prefix"
                                value={formState.qdrantCollectionPrefix}
                                onChange={(event) => handleFieldChange('qdrantCollectionPrefix', event.target.value)}
                                helperText={formState.vectorStoragePosture === 'SHARED'
                                  ? `Optional override. Leave blank to derive the collection prefix from the ${deploymentTerm.lowercase}’s customer and tenant binding.`
                                  : 'Optional override. Use only when you need a specific collection naming boundary in an external Qdrant cluster.'}
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.qdrantPreferGrpc}
                                    onChange={(event) => handleFieldChange('qdrantPreferGrpc', event.target.checked)}
                                  />
                                )}
                                label="Prefer Qdrant gRPC transport"
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox
                                    checked={formState.qdrantManagedCollectionsEnabled}
                                    onChange={(event) => handleFieldChange('qdrantManagedCollectionsEnabled', event.target.checked)}
                                    disabled={!canEdit || saveMutation.isPending || (formState.vectorProvisioningMode === 'PLATFORM_MANAGED' || formState.vectorStoragePosture === 'SHARED')}
                                  />
                                )}
                                label={formState.vectorProvisioningMode === 'PLATFORM_MANAGED'
                                  ? 'Platform-managed Qdrant Cloud always reconciles one collection per configured entity type'
                                  : formState.vectorStoragePosture === 'SHARED'
                                    ? `Shared Qdrant posture uses tenant-scoped shared-handle registry and disables ${deploymentTerm.lowercase}-owned collection reconciliation.`
                                  : `Let the platform create or reconcile Qdrant collections for this ${deploymentTerm.lowercase}`}
                              />
                            </Grid>
                          </>
                        ) : null}

                        {showVectorConnection && formState.vectorStrategy === 'pinecone' ? (
                          <>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Pinecone index"
                                value={formState.pineconeIndexName}
                                onChange={(event) => handleFieldChange('pineconeIndexName', event.target.value)}
                                helperText={formState.vectorProvisioningMode === 'PLATFORM_MANAGED'
                                  ? 'Required. The platform manages this serverless index name directly.'
                                  : 'Required unless the platform can derive it from the API host.'}
                              />
                            </Grid>
                            <Grid item xs={12} md={4}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Pinecone dimensions"
                                value={formState.pineconeDimensions}
                                onChange={(event) => handleFieldChange('pineconeDimensions', event.target.value)}
                                helperText="Default 1536"
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <Alert severity={formState.vectorProvisioningMode === 'PLATFORM_MANAGED' ? 'info' : 'warning'}>
                                {formState.vectorProvisioningMode === 'PLATFORM_MANAGED'
                                  ? 'Pinecone platform-managed mode is active. Apply will create or reconcile the serverless index through the provider control plane, resolve the host, and bind runtime to that managed resource.'
                                  : 'Pinecone is currently in bring-your-own mode. The target index and API host binding must already exist before runtime traffic depends on it.'}
                              </Alert>
                            </Grid>
                            {formState.vectorProvisioningMode === 'PLATFORM_MANAGED' ? (
                              <>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Pinecone cloud"
                                    value={formState.pineconeCloud}
                                    onChange={(event) => handleFieldChange('pineconeCloud', event.target.value)}
                                    helperText="Used for platform-managed serverless index provisioning. Example: aws"
                                  />
                                </Grid>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Pinecone region"
                                    value={formState.pineconeRegion}
                                    onChange={(event) => handleFieldChange('pineconeRegion', event.target.value)}
                                    helperText="Required for platform-managed serverless index provisioning. Example: us-east-1"
                                  />
                                </Grid>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Pinecone metric"
                                    value={formState.pineconeMetric}
                                    onChange={(event) => handleFieldChange('pineconeMetric', event.target.value)}
                                    helperText="Supported values: cosine, dotproduct, euclidean"
                                  />
                                </Grid>
                                <Grid item xs={12}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Resolved Pinecone API host"
                                    value={formState.pineconeApiHost}
                                    InputProps={{ readOnly: true }}
                                    helperText="Resolved during apply after Pinecone serverless provisioning completes."
                                  />
                                </Grid>
                                <Grid item xs={12}>
                                  <FormControlLabel
                                    control={(
                                      <Checkbox disabled={!canEdit || saveMutation.isPending}
                                        checked={formState.pineconeDeletionProtectionEnabled}
                                        onChange={(event) => handleFieldChange('pineconeDeletionProtectionEnabled', event.target.checked)}
                                      />
                                    )}
                                    label="Enable Pinecone deletion protection for the platform-managed index"
                                  />
                                </Grid>
                              </>
                            ) : (
                              <>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Pinecone environment"
                                    value={formState.pineconeEnvironment}
                                    onChange={(event) => handleFieldChange('pineconeEnvironment', event.target.value)}
                                    helperText="Required unless API host is supplied."
                                  />
                                </Grid>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Pinecone project ID"
                                    value={formState.pineconeProjectId}
                                    onChange={(event) => handleFieldChange('pineconeProjectId', event.target.value)}
                                    helperText="Optional. Used when the host should be composed from index, project, and environment."
                                  />
                                </Grid>
                                <Grid item xs={12}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Pinecone API host"
                                    value={formState.pineconeApiHost}
                                    onChange={(event) => handleFieldChange('pineconeApiHost', event.target.value)}
                                    helperText="Optional. Use when you want to target a fully qualified Pinecone host."
                                  />
                                </Grid>
                              </>
                            )}
                            <Grid item xs={12}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Pinecone namespace prefix"
                                value={formState.pineconeNamespacePrefix}
                                onChange={(event) => handleFieldChange('pineconeNamespacePrefix', event.target.value)}
                                helperText={formState.vectorStoragePosture === 'SHARED'
                                  ? `Optional override. Leave blank to derive the namespace prefix from the ${deploymentTerm.lowercase}’s customer and tenant binding.`
                                  : `Optional override. Use when this ${deploymentTerm.lowercase} must stay inside a dedicated namespace family within the Pinecone index.`}
                              />
                            </Grid>
                          </>
                        ) : null}

                        {showVectorConnection && formState.vectorStrategy === 'weaviate' ? (
                          <>
                            <Grid item xs={12}>
                              <Alert severity="info">
                                Weaviate uses external managed-service mode in the platform. Point the {deploymentTerm.lowercase} at an existing Weaviate Cloud cluster, then let the platform verify connectivity and bind runtime config.
                              </Alert>
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Weaviate scheme"
                                value={formState.weaviateScheme}
                                onChange={(event) => handleFieldChange('weaviateScheme', event.target.value)}
                                helperText="Default https"
                              />
                            </Grid>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Weaviate host"
                                value={formState.weaviateHost}
                                onChange={(event) => handleFieldChange('weaviateHost', event.target.value)}
                                helperText="Required. Hostname of the Weaviate cluster."
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Weaviate port"
                                value={formState.weaviatePort}
                                onChange={(event) => handleFieldChange('weaviatePort', event.target.value)}
                                helperText="Default 443"
                              />
                            </Grid>
                            <Grid item xs={12} md={3}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Weaviate timeout (s)"
                                value={formState.weaviateTimeout}
                                onChange={(event) => handleFieldChange('weaviateTimeout', event.target.value)}
                                helperText="Optional request timeout."
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.weaviateConsistencyLevelStrong}
                                    onChange={(event) => handleFieldChange('weaviateConsistencyLevelStrong', event.target.checked)}
                                  />
                                )}
                                label="Request strong consistency from Weaviate"
                              />
                            </Grid>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Weaviate class prefix"
                                value={formState.weaviateClassPrefix}
                                onChange={(event) => handleFieldChange('weaviateClassPrefix', event.target.value)}
                                helperText={formState.vectorStoragePosture === 'SHARED'
                                  ? 'Optional override. Leave blank to derive the class prefix from the customer binding.'
                                  : `Optional override. Use when this ${deploymentTerm.lowercase} should write to a dedicated Weaviate class family.`}
                              />
                            </Grid>
                            <Grid item xs={12} md={6}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Weaviate tenant name"
                                value={formState.weaviateTenantName}
                                onChange={(event) => handleFieldChange('weaviateTenantName', event.target.value)}
                                helperText={formState.vectorStoragePosture === 'SHARED'
                                  ? 'Optional override. Leave blank to derive the tenant name from the tenant binding.'
                                  : 'Optional. Only needed when you want to target a specific Weaviate tenant explicitly.'}
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox
                                    checked={formState.weaviateNativeMultiTenancyEnabled}
                                    onChange={(event) => handleFieldChange('weaviateNativeMultiTenancyEnabled', event.target.checked)}
                                    disabled={!canEdit || saveMutation.isPending || (formState.vectorStoragePosture === 'SHARED')}
                                  />
                                )}
                                label={formState.vectorStoragePosture === 'SHARED'
                                  ? 'Shared Weaviate posture always requires native multi-tenancy'
                                  : 'Enable native Weaviate multi-tenancy'}
                              />
                            </Grid>
                          </>
                        ) : null}

                        {showVectorConnection && formState.vectorStrategy === 'milvus' ? (
                          <>
                            <Grid item xs={12}>
                              <Alert severity={formState.vectorProvisioningMode === 'PLATFORM_MANAGED' ? 'info' : 'warning'}>
                                {formState.vectorProvisioningMode === 'PLATFORM_MANAGED'
                                  ? `Zilliz Cloud platform-managed mode is active. Apply will provision or reuse a managed Zilliz Cloud cluster, store ${deploymentTerm.lowercase}-scoped runtime credentials, and bind the resolved Milvus endpoint into runtime config.`
                                  : 'Milvus is in bring-your-own mode. Use this for an existing Milvus or Zilliz endpoint that you operate outside the platform.'}
                              </Alert>
                            </Grid>
                            {formState.vectorProvisioningMode === 'PLATFORM_MANAGED' ? (
                              <>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Zilliz Cloud project ID"
                                    value={formState.zillizCloudProjectId}
                                    onChange={(event) => handleFieldChange('zillizCloudProjectId', event.target.value)}
                                    helperText="Required. The project that owns the managed cluster."
                                  />
                                </Grid>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Zilliz Cloud region ID"
                                    value={formState.zillizCloudRegionId}
                                    onChange={(event) => handleFieldChange('zillizCloudRegionId', event.target.value)}
                                    helperText="Required. Example: gcp-us-west1 or aws-eu-central-1."
                                  />
                                </Grid>
                                <Grid item xs={12} md={4}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    select
                                    fullWidth
                                    label="Zilliz cluster plan"
                                    value={formState.zillizCloudClusterPlan}
                                    onChange={(event) => handleFieldChange('zillizCloudClusterPlan', event.target.value)}
                                    helperText="Choose the managed Zilliz Cloud plan the platform should provision."
                                  >
                                    <MenuItem value="Free">Free</MenuItem>
                                    <MenuItem value="Serverless">Serverless</MenuItem>
                                    <MenuItem value="Standard">Standard</MenuItem>
                                    <MenuItem value="Enterprise">Enterprise</MenuItem>
                                  </TextField>
                                </Grid>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Zilliz cluster name override"
                                    value={formState.zillizCloudClusterNameOverride}
                                    onChange={(event) => handleFieldChange('zillizCloudClusterNameOverride', event.target.value)}
                                    helperText={`Optional. Otherwise the cluster name is derived from the ${deploymentTerm.lowercase} id.`}
                                  />
                                </Grid>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Resolved Milvus host"
                                    value={formState.milvusHost}
                                    InputProps={{ readOnly: true }}
                                    helperText="Resolved during apply after Zilliz Cloud provisioning completes."
                                  />
                                </Grid>
                                {['Standard', 'Enterprise'].includes(formState.zillizCloudClusterPlan.trim()) ? (
                                  <>
                                    <Grid item xs={12} md={3}>
                                      <TextField disabled={!canEdit || saveMutation.isPending}
                                        select
                                        fullWidth
                                        label="Zilliz CU type"
                                        value={formState.zillizCloudCuType}
                                        onChange={(event) => handleFieldChange('zillizCloudCuType', event.target.value)}
                                        helperText="Required for Standard and Enterprise clusters."
                                      >
                                        <MenuItem value="Performance-optimized">Performance-optimized</MenuItem>
                                        <MenuItem value="Capacity-optimized">Capacity-optimized</MenuItem>
                                      </TextField>
                                    </Grid>
                                    <Grid item xs={12} md={3}>
                                      <TextField disabled={!canEdit || saveMutation.isPending}
                                        fullWidth
                                        label="Zilliz CU size"
                                        value={formState.zillizCloudCuSize}
                                        onChange={(event) => handleFieldChange('zillizCloudCuSize', event.target.value)}
                                        helperText="Required positive integer for Standard and Enterprise clusters."
                                      />
                                    </Grid>
                                  </>
                                ) : null}
                                <Grid item xs={12} md={3}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Resolved Milvus port"
                                    value={formState.milvusPort}
                                    InputProps={{ readOnly: true }}
                                    helperText="Resolved during apply after Zilliz Cloud provisioning completes."
                                  />
                                </Grid>
                              </>
                            ) : (
                              <>
                                <Grid item xs={12} md={6}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Milvus host"
                                    value={formState.milvusHost}
                                    onChange={(event) => handleFieldChange('milvusHost', event.target.value)}
                                    helperText="Required. Hostname of the Milvus cluster."
                                  />
                                </Grid>
                                <Grid item xs={12} md={2}>
                                  <TextField disabled={!canEdit || saveMutation.isPending}
                                    fullWidth
                                    label="Milvus port"
                                    value={formState.milvusPort}
                                    onChange={(event) => handleFieldChange('milvusPort', event.target.value)}
                                    helperText="Default 19530"
                                  />
                                </Grid>
                              </>
                            )}
                            <Grid item xs={12} md={2}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Milvus database"
                                value={formState.milvusDatabaseName}
                                onChange={(event) => handleFieldChange('milvusDatabaseName', event.target.value)}
                                helperText="Default default"
                              />
                            </Grid>
                            <Grid item xs={12} md={2}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Milvus timeout (s)"
                                value={formState.milvusTimeout}
                                onChange={(event) => handleFieldChange('milvusTimeout', event.target.value)}
                                helperText="Optional request timeout."
                              />
                            </Grid>
                            <Grid item xs={12} md={8}>
                              <TextField disabled={!canEdit || saveMutation.isPending}
                                fullWidth
                                label="Milvus collection prefix"
                                value={formState.milvusCollectionPrefix}
                                onChange={(event) => handleFieldChange('milvusCollectionPrefix', event.target.value)}
                                helperText={formState.vectorStoragePosture === 'SHARED'
                                  ? `Optional override. Leave blank to derive the collection prefix from the ${deploymentTerm.lowercase}’s customer and tenant binding.`
                                  : `Optional override. Use when this ${deploymentTerm.lowercase} should stay inside a dedicated Milvus collection family.`}
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.milvusSecure}
                                    onChange={(event) => handleFieldChange('milvusSecure', event.target.checked)}
                                  />
                                )}
                                label="Use secure Milvus transport"
                              />
                            </Grid>
                            <Grid item xs={12}>
                              <FormControlLabel
                                control={(
                                  <Checkbox disabled={!canEdit || saveMutation.isPending}
                                    checked={formState.milvusFlushOnWrite}
                                    onChange={(event) => handleFieldChange('milvusFlushOnWrite', event.target.checked)}
                                  />
                                )}
                                label="Flush Milvus on every write"
                              />
                            </Grid>
                          </>
                        ) : null}
                      </Grid>
                      </Box>

                      {!scoped && saveMutation.isError ? (
                        <Alert severity="error">
                          {saveMutation.error instanceof Error
                            ? saveMutation.error.message
                            : 'Failed to save provider config'}
                        </Alert>
                      ) : null}
                      {!scoped && saveMutation.isSuccess ? (
                        <Alert severity="success">Provider config draft saved.</Alert>
                      ) : null}

                      {!scoped ? <Stack direction="row" spacing={1.5}>
                        <Button
                          variant="contained"
                          startIcon={<SaveRoundedIcon />}
                          onClick={() => { void handleSave()?.catch(() => undefined) }}
                          disabled={!canEdit || saveMutation.isPending || draftQuery.isLoading || !draftDirty || Boolean(rawProvider.error) || Boolean(retrievalErrors.length)}
                        >
                          {saveMutation.isPending ? 'Saving...' : 'Save provider config'}
                        </Button>
                        <Button
                          variant="outlined"
                          onClick={handleDiscard}
                          disabled={saveMutation.isPending}
                        >
                          Reset form
                        </Button>
                      </Stack> : null}
                    </>
                  ) : null}
                </Stack>
              </CardContent>
            </Card>
          </Grid>

          {!scoped ? <Grid item xs={12} lg={5}>
            <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
              <CardContent>
                <Stack spacing={2}>
                  <Box>
                    <Typography variant="h6">Provider summary</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                      High-level summary of the provider profile currently in the form.
                    </Typography>
                  </Box>

                  <Stack direction="row" spacing={1} flexWrap="wrap">
                    <Chip label={`${summaryItems.length} active settings`} color="primary" />
                    <Chip label={`${formState.llmProvider}/${formState.embeddingProvider}/${formState.vectorStrategy}`} variant="outlined" />
                  </Stack>

                  <Divider />

                  <List dense disablePadding>
                    {summaryItems.map((item) => (
                      <ListItem disableGutters key={item.label}>
                        <ListItemText primary={item.label} secondary={item.value} />
                      </ListItem>
                    ))}
                  </List>
                </Stack>
              </CardContent>
            </Card>
          </Grid> : null}
        </Grid>
      ) : null}
    </Stack></ConfigurationSurface>
    </Box></Box>
  )
}
