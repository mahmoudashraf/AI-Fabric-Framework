import {createHash} from 'node:crypto';
import {readFileSync} from 'node:fs';
import {execFileSync} from 'node:child_process';
import path from 'node:path';
import {Api, digest, privateJson, privateWrite} from './journey-api.mjs';
import {JourneyBlocked, qualificationDocument, TARGET} from './brain-journey.mjs';
import {observedLocalTls} from './engage-browser-policy.mjs';

const encoded = value => encodeURIComponent(value);
const read = async (api, resource, options) => (await api.request(resource, options)).value;
const requireThat = (condition, code, detail) => { if (!condition) throw new JourneyBlocked(code, detail); };
const localHttps = (value, policy, role = 'runtime') => {
  try {
    const url = new URL(value);
    if (url.protocol !== 'https:' || url.username || url.password) return false;
    if (policy) {
      if (url.port) return false;
      if (role === 'asset') return url.origin === policy.apiOrigin;
      const label = url.hostname.endsWith('.' + policy.suffix) ? url.hostname.slice(0, -policy.suffix.length - 1) : '';
      return /^[a-z0-9][a-z0-9-]*$/.test(label) && url.origin !== policy.apiOrigin;
    }
    return ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname) || url.hostname.endsWith('.localhost') || url.hostname.endsWith('.test');
  } catch { return false; }
};

export function validateEngageTlsProfile(profile, outer, target) {
  const text = value => typeof value === 'string' && value.length > 0;
  requireThat(profile?.schemaVersion === 1 && profile.configured === true && text(profile.installationId)
    && text(outer?.installationId) && profile.outerInstallationId === outer.installationId
    && target?.id === TARGET && target.active === true && target.providerType === 'COOLIFY'
    && profile.serverUuid === target.providerConfig?.serverUuid && profile.destinationUuid === target.providerConfig?.destinationUuid
    && text(profile.serverUuid) && text(profile.destinationUuid) && text(profile.suffix)
    && /^[a-z0-9][a-z0-9.-]*\.[a-z0-9-]+$/.test(profile.suffix) && profile.suffix !== 'sslip.io'
    && profile.appsDomain === 'apps.' + profile.suffix
    && profile.sans?.includes('*.' + profile.suffix) && profile.sans.includes('*.' + profile.appsDomain)
    && text(profile.spkiSha256) && text(profile.leafFingerprint256) && text(profile.caFingerprint256),
  'ENGAGE_TLS_INSTALLATION_BINDING_REQUIRED', 'Use the private TLS receipt bound to this outer installation and exact local Coolify server/destination, not an arbitrary sslip.io suffix.');
  return {schemaVersion: 1, installationId: profile.installationId, outerInstallationId: profile.outerInstallationId,
    serverUuid: profile.serverUuid, destinationUuid: profile.destinationUuid, suffix: profile.suffix, appsDomain: profile.appsDomain,
    apiOrigin: `https://api.${profile.suffix}`, spkiSha256: profile.spkiSha256,
    leafFingerprint256: profile.leafFingerprint256, caFingerprint256: profile.caFingerprint256,
    routeTlsVerified: profile.routeTlsVerified === true, publicDnsTlsVerified: profile.publicDnsTlsVerified === true};
}

export function engageOrigin(value, policy) {
  let url;
  try { url = new URL(value); } catch { /* Report the bounded installation requirement below. */ }
  const appLabel = policy && url?.hostname.endsWith('.' + policy.appsDomain)
    ? url.hostname.slice(0, -policy.appsDomain.length - 1) : '';
  requireThat(url?.protocol === 'https:' && !url.port && !url.username && !url.password && !url.search && !url.hash
    && url.pathname === '/' && url.origin === value
    && (policy ? /^[a-z0-9][a-z0-9-]*$/.test(appLabel) : url.hostname.endsWith('.localhost') || url.hostname.endsWith('.test')),
  'ENGAGE_LOCAL_HTTPS_ORIGIN_REQUIRED', 'Supply the exact local standalone HTTPS origin, without a port; localhost:19882 is only a separate shell preview.');
  return url;
}

export function engageShellPreview(value = 'http://localhost:19882') {
  let url;
  try { url = new URL(value); } catch { /* Keep preview errors explicit. */ }
  requireThat(url && ['http:', 'https:'].includes(url.protocol) && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)
    && url.port && !url.username && !url.password && !url.search && !url.hash && url.pathname === '/',
  'ENGAGE_LOCAL_PREVIEW_REQUIRED', 'The separate shell preview must remain on an explicit loopback port, not replace the standalone app origin.');
  return url;
}

export function requireVerifiedEngageRelease(release, brainId, artifactId) {
  requireThat(release?.deploymentId === brainId && release.targetProfileId === TARGET && release.sourceArtifactId === artifactId
    && release.status === 'APPLIED_VERIFIED' && release.verificationStatus === 'PASSED' && release.provisioningStatus === 'ACTIVE',
  'ENGAGE_VERIFIED_RELEASE_REQUIRED', 'Engage must bind the exact genuinely verified release of this owned Brain and local target.');
  return release;
}

export function engageCreateRequest(catalogue, consumerId, origin, runId, policy) {
  const app = engageOrigin(origin, policy);
  const pack = catalogue.experiencePacks?.find(row => row.code === 'generic-workspace' && row.version === '1.0.0' && row.enabled);
  const connection = catalogue.connectionProfiles?.find(row => row.code === 'runtime-anonymous-direct' && row.version === '1.0.0' && row.enabled);
  const auth = catalogue.authenticationProfiles?.find(row => row.code === 'none' && row.version === '1.0.0' && row.enabled);
  requireThat(pack && connection && auth, 'ENGAGE_CATALOGUE_UNAVAILABLE', 'The actual generic, anonymous-runtime and no-login profiles must be available.');
  return {consumerId, displayName: `Local company knowledge ${runId.slice(0, 8)}`,
    experiencePackCode: pack.code, experiencePackVersion: pack.version,
    connectionMode: 'PUBLIC_RUNTIME_ANONYMOUS', connectionProfileCode: connection.code, connectionProfileVersion: connection.version,
    connectionConfiguration: {}, allowedOrigins: [], deliveryMode: 'STANDALONE', appSlug: app.hostname.split('.')[0], customDomains: [],
    interactionPolicy: 'PUBLIC', authProfileCode: auth.code, authProfileVersion: auth.version, authConfiguration: {},
    configuration: {app: {assistantLabel: 'Company knowledge'}, capabilities: {currentPage: false, handover: false}}};
}

function requireInstallation(installation, customerId, consumerId, origin) {
  requireThat(installation?.customerId === customerId && installation.consumerId === consumerId
    && installation.deliveryMode === 'standalone' && installation.interactionPolicy === 'public'
    && installation.experiencePackCode === 'generic-workspace' && installation.connectionProfileCode === 'runtime-anonymous-direct'
    && installation.authProfileCode === 'none' && installation.appUrl === origin
    && installation.allowedOrigins?.length === 1 && installation.allowedOrigins[0] === origin,
  'ENGAGE_INSTALLATION_SCOPE_CHANGED', 'The actual standalone app, owner, profiles or HTTPS origin differ from the reviewed local request.');
}

export async function adoptEngageUiReceipt(context, brainId, origin, releases) {
  const {owner, checkpoints, bootstrap} = context;
  const receiptPath = context.engageUiReceipt ?? checkpoints.value.engageUiAdoption?.receiptPath;
  const input = privateJson(receiptPath);
  let receipt = input, retainedReview;
  const reconciled = input.schemaVersion === 'loomai-local-engage-ui-existing-review-v1';
  if (reconciled) {
    receipt = privateJson(input.originalUiResult);
    const prior = privateJson(input.priorReviewResult);
    const fileHash = file => createHash('sha256').update(readFileSync(file)).digest('hex');
    const keys = ['customerId', 'ownerActorId', 'brainId', 'targetProfileId', 'releaseId', 'installationId', 'consumerId', 'appUrl'];
    const onlyDeskWarnings = rows => Array.isArray(rows) && rows.every(row => row.method === 'GET'
      && row.path === `/api/deployments/${encoded(brainId)}/desk` && row.status === 403);
    requireThat(input.status === 'UI_CREATED_IDENTITY_RECONCILED_REVIEW_RETAINED'
      && input.existingUiCreatedIdentityVerified === true && input.firstCreateUiVerified === false
      && input.ownSessionLoggedOut === true && input.reviewNotRepeated === true && input.createdAgain === false
      && input.activated === false && input.published === false && input.applied === false
      && input.blockedRequests?.length === 0 && input.pageErrors?.length === 0 && onlyDeskWarnings(input.httpFailures)
      && input.originalUiResultSha256 === fileHash(input.originalUiResult)
      && input.priorReviewResultSha256 === fileHash(input.priorReviewResult)
      && keys.every(key => input[key] === receipt[key] && input[key] === prior[key])
      && receipt.status === 'INCOMPLETE_NO_RETRY' && receipt.firstCreateUiVerified === false
      && receipt.failures?.length === 1 && receipt.failures[0] === 'OWNER_LOGOUT_UNCONFIRMED'
      && onlyDeskWarnings(receipt.networkFailures)
      && receipt.createResponse?.installationId === input.installationId
      && receipt.connectionResponse?.consumerId === input.consumerId
      && digest(input.installation?.configuration) === digest(receipt.installation?.configuration)
      && input.review && digest(input.review) === digest(prior.review)
      && input.review.customerId === input.customerId && input.review.installationId === input.installationId
      && input.review.consumerId === input.consumerId && input.review.deploymentId === brainId
      && input.review.targetProfileId === TARGET && input.review.releaseId === input.releaseId
      && input.review.unrelatedChanges === false,
    'ENGAGE_UI_RECONCILIATION_INVALID', 'Use the exact separately reconciled UI identity with unchanged original failure/review files; do not relabel incomplete first-create proof as PASS.');
    retainedReview = input.review;
  }
  const scope = {customerId: bootstrap.customerId, brainId, targetProfileId: TARGET};
  const completedUiProof = receipt.status === 'PASS' && receipt.firstCreateUiVerified === true
    && receipt.checks?.oneFormCreate === true && receipt.checks.savedDraftReadBack === true
    && receipt.checks.exactVerifiedConnection === true && receipt.checks.ownSessionLoggedOut === true;
  requireThat(receipt?.schemaVersion === 'loomai-local-engage-ui-create-v1' && (completedUiProof || reconciled)
    && receipt.activated === false
    && receipt.customerId === scope.customerId && receipt.brainId === brainId && receipt.targetProfileId === TARGET
    && receipt.apiOrigin === context.apiBase && receipt.ownerActorId === context.ownerActorId
    && receipt.appUrl === origin && receipt.observedAt && receipt.checks?.baselineAppCount === 0
    && ['UI_CREATED', 'EXISTING_EXACT_REUSED'].includes(receipt.connectionOrigin)
    && typeof receipt.createIdempotencyKey === 'string' && receipt.createIdempotencyKey.length > 0,
  'ENGAGE_UI_RECEIPT_INVALID', 'Adopt only the successful first-create Console receipt of this exact installation and signed-in owner.');
  const connection = receipt.connection, submitted = receipt.createRequest, saved = receipt.installation;
  requireThat(connection?.customerId === scope.customerId && connection.consumerId === receipt.consumerId
    && connection.boundDeploymentId === brainId && connection.boundTargetProfileId === TARGET
    && connection.boundReleaseId === receipt.releaseId && connection.status === 'ACTIVE'
    && saved?.installationId === receipt.installationId && saved.consumerId === receipt.consumerId
    && saved.status === 'DRAFT' && saved.appSlug === receipt.appSlug
    && submitted?.consumerId === receipt.consumerId && submitted.appSlug === receipt.appSlug
    && ['STANDALONE', 'standalone'].includes(submitted.deliveryMode) && ['PUBLIC', 'public'].includes(submitted.interactionPolicy)
    && submitted.experiencePackCode === saved.experiencePackCode && submitted.experiencePackVersion === saved.experiencePackVersion
    && submitted.connectionProfileCode === saved.connectionProfileCode && submitted.connectionProfileVersion === saved.connectionProfileVersion
    && submitted.authProfileCode === saved.authProfileCode && submitted.authProfileVersion === saved.authProfileVersion,
  'ENGAGE_UI_RECEIPT_SCOPE_CHANGED', 'The actual UI request, saved app and connection must agree; no API-create receipt is synthesized.');
  requireInstallation(saved, scope.customerId, receipt.consumerId, origin);
  requireThat(releases.some(release => release.id === receipt.releaseId && release.deploymentId === brainId
    && release.targetProfileId === TARGET && release.status === 'APPLIED_VERIFIED'
    && release.verificationStatus === 'PASSED' && release.provisioningStatus === 'ACTIVE'),
  'ENGAGE_UI_RELEASE_NOT_VERIFIED', 'The original UI connection release must still have genuine verified evidence.');
  requireThat(!checkpoints.value.steps['engage-installation'] && !checkpoints.value.steps['engage-connection'],
    'ENGAGE_UI_ADOPTION_CONFLICT', 'Existing API-create checkpoints cannot be overwritten or relabeled as UI proof.');
  const customer = `/api/platform/customers/${encoded(scope.customerId)}`;
  const currentConsumer = (await read(owner, `${customer}/consumers`)).find(row => row.consumerId === receipt.consumerId);
  const installation = await read(owner, `${customer}/ai-workspace-installations/${encoded(receipt.installationId)}`);
  const expectedBinding = checkpoints.value.engageBinding;
  requireThat(currentConsumer?.customerId === scope.customerId && currentConsumer.status === 'ACTIVE'
    && currentConsumer.boundDeploymentId === brainId && currentConsumer.boundTargetProfileId === TARGET
    && currentConsumer.boundReleaseId === (expectedBinding?.releaseId ?? connection.boundReleaseId)
    && currentConsumer.bindingRevision === (expectedBinding?.bindingRevision ?? connection.bindingRevision)
    && (!expectedBinding || expectedBinding.consumerId === receipt.consumerId),
  'ENGAGE_UI_CONNECTION_MOVED', 'The real owner connection changed outside the reviewed UI or explicit binding checkpoint.');
  requireInstallation(installation, scope.customerId, receipt.consumerId, origin);
  requireThat(installation.installationId === receipt.installationId && ['DRAFT', 'ACTIVE'].includes(installation.status)
    && installation.appSlug === saved.appSlug && installation.displayName === saved.displayName
    && digest(installation.configuration) === digest(saved.configuration)
    && ['experiencePackVersion', 'connectionProfileVersion', 'authProfileVersion'].every(key => installation[key] === saved[key]),
  'ENGAGE_UI_INSTALLATION_MOVED', 'Preserve the actual UI configuration and appearance; a changed app must be reviewed explicitly.');
  const command = {...scope, receiptPath, receiptDigest: digest(input), installationId: receipt.installationId, consumerId: receipt.consumerId};
  const adoption = await checkpoints.once('engage-ui-adoption', command,
    async () => ({...command, releaseId: receipt.releaseId, adoptedAt: new Date().toISOString(),
      evidenceOrigin: reconciled ? 'ACTUAL_CONSOLE_CREATED_IDENTITY_RECONCILED' : 'ACTUAL_CONSOLE_FIRST_CREATE',
      firstCreateUiVerified: receipt.firstCreateUiVerified,
      ...(reconciled ? {originalWrapperStatus: receipt.status, originalWrapperFailures: receipt.failures,
        originalHttpWarnings: receipt.networkFailures, retainedReview} : {}),
      connection, installation: saved, lifecycleSubmitted: false}));
  checkpoints.value.engageUiAdoption = adoption; checkpoints.save();
  return {connection, consumer: currentConsumer, installation, retainedReview};
}

export function requireEngageReadiness(readiness, installation, release, policy) {
  requireThat(readiness?.installationId === installation.installationId && readiness.consumerId === installation.consumerId
    && readiness.deploymentId === release.deploymentId && readiness.releaseId === release.id
    && typeof readiness.assignmentRevision === 'string' && readiness.assignmentRevision.length > 0,
  'ENGAGE_ASSIGNMENT_CHANGED', 'Readiness must describe this exact app connection and verified release.');
  const blocked = readiness.checks?.filter(check => check.status === 'BLOCKED') ?? [];
  const required = ['ASSIGNMENT', 'ASSETS', 'APP_DOMAIN', 'APP_DELIVERY', 'RUNTIME_URL', 'ANONYMOUS_BOOTSTRAP', 'RUNTIME_CORS', 'PUBLIC_TOKEN_KEY', 'PUBLIC_TOKEN_POLICY'];
  requireThat(readiness.ready === true && blocked.length === 0
    && required.every(code => readiness.checks?.some(check => check.code === code && check.status === 'PASSED')),
  'ENGAGE_READINESS_BLOCKED', `Actual Engage readiness is blocked: ${blocked.map(check => `${check.code}: ${check.message}`).join('; ') || 'required stored readiness checks are missing'}. TLS and published runtime configuration are not bypassed.`);
  requireThat(localHttps(readiness.runtimeBaseUrl, policy), 'ENGAGE_HTTPS_RUNTIME_REQUIRED',
    'The browser-facing runtime endpoint must use real HTTPS; native internal API addresses are not browser origins.');
  requireThat(!policy || (policy.routeTlsVerified && policy.publicDnsTlsVerified)
    || observedLocalTls(policy, readiness.runtimeBaseUrl), 'ENGAGE_TLS_PROFILE_PENDING',
    'Require actual public TLS or installation-bound private-CA lab probes; local proof never qualifies public DNS.');
  return readiness;
}

export function requirePublicEngageProjection(manifest, bootstrap, installation, readiness, origin, policy) {
  requireThat(manifest?.schemaVersion === 'loomai-ai-workspace-installation-v2'
    && bootstrap?.schemaVersion === 'loomai-ai-workspace-app-bootstrap-v1'
    && manifest.installationId === installation.installationId && bootstrap.installationId === installation.installationId
    && manifest.assignmentRevision === readiness.assignmentRevision && manifest.delivery?.appUrl === origin
    && manifest.delivery.mode === 'standalone' && bootstrap.delivery?.appUrl === origin && bootstrap.delivery.mode === 'standalone'
    && manifest.connection?.runtimeBaseUrl === readiness.runtimeBaseUrl && manifest.connection?.mode === 'public-runtime-anonymous'
    && manifest.connection?.profileCode === 'runtime-anonymous-direct' && manifest.authentication?.profileCode === 'none'
    && bootstrap.interactionPolicy === 'public' && manifest.workspace?.experiencePack?.code === 'generic-workspace',
  'ENGAGE_PUBLIC_PROJECTION_CHANGED', 'The anonymous public manifest/bootstrap must agree with the owned verified binding and exact app origin.');
  const assets = [bootstrap.installer, manifest.workspace?.asset, manifest.workspace?.experiencePack];
  requireThat(assets.every(asset => {
    return localHttps(asset?.url, policy, 'asset') && /^sha384-[A-Za-z0-9+/=]+$/.test(asset?.integrity ?? '');
  }), 'ENGAGE_BROWSER_ASSETS_NOT_HTTPS', 'Browser assets must use HTTPS with their actual integrity metadata, not an internal HTTP control-plane address.');
}

export function publicDocumentProof(checkpoints, detail, fixture, forbiddenVisibleValues, scope, projectionProof) {
  const qualification = checkpoints.documentQualification, approval = checkpoints.documentApproval;
  const uploaded = checkpoints.steps?.['document-upload'];
  const source = detail?.source;
  const sha256 = createHash('sha256').update(fixture.content, 'utf8').digest('hex');
  const pending = reason => ({status: 'PENDING', sourceId: qualification?.sourceId, reason});
  if (!scope?.brainId || scope.targetProfileId !== TARGET || !scope.releaseId) return pending('EXACT_RELEASE_SCOPE_NOT_PROVEN');
  if (qualification?.status !== 'PASS' || !source || source.sourceId !== qualification.sourceId) return pending('EXACT_SOURCE_NOT_PROVEN');
  const projection = projectionProof?.compiled?.sources?.find(row => row.id === 'approved-local-policy');
  const explicit = projectionProof?.approval;
  const exactProjection = explicit?.scope === 'SINGLE_FICTIONAL_LOCAL_QUALIFICATION_POLICY'
    && explicit.releaseId === scope.releaseId && explicit.sourceId === source.sourceId
    && explicit.activeVersion === source.activeVersion && explicit.sha256 === sha256
    && projection?.enabled === true && projection.adapterType === 'deployment-private-vector'
    && projection.datasetRef === 'document-knowledge' && projection.entityType === 'document'
    && digest(projection.authModes) === digest(['PUBLIC_RUNTIME_ANONYMOUS'])
    && projection.filters?.datasetId === 'document-knowledge'
    && projection.filters._aiDocumentSourceId === source.sourceId
    && projection.filters._aiDocumentSourceVersion === source.activeVersion;
  if (source.metadata?.publicationStatus !== 'PUBLIC_APPROVED' && !exactProjection) return pending('ACTUAL_PUBLIC_APPROVAL_NOT_PROVEN');
  const uploadReference = uploaded?.result?.objectReference;
  const sameObject = typeof uploadReference === 'string' && (source.objectReference === uploadReference
    || source.objectLocatorDigest === createHash('sha256').update(uploadReference, 'utf8').digest('hex'));
  if (uploaded?.state !== 'CONFIRMED' || uploaded.result?.sha256 !== sha256 || !sameObject
    || approval?.sourceId !== source.sourceId || approval.sha256 !== sha256 || !approval.approvedAt
    || !approval.planId || approval.preview?.planId !== approval.planId) return pending('APPROVED_UPLOAD_AND_PREVIEW_NOT_PROVEN');
  if (source.status !== 'ACTIVE' || !Number.isInteger(source.activeVersion) || source.activeVersion < 1
    || source.activeVersion !== qualification.activeVersion || source.failureCode) return pending('EXACT_APPROVED_INDEX_VERSION_NOT_PROVEN');
  return {schemaVersion: 'loomai-local-public-document-proof-v1', status: 'PASS', sourceId: source.sourceId,
    brainId: scope.brainId, targetProfileId: scope.targetProfileId, releaseId: scope.releaseId,
    publicationStatus: 'PUBLIC_APPROVED', approvedAt: approval.approvedAt, sha256,
    approvalBasis: exactProjection ? 'EXPLICIT_SINGLE_FIXTURE_APPROVAL_AND_IMMUTABLE_SOURCE_VERSION_FILTER'
      : 'USER_AUTHORIZED_FIXTURE_PREVIEW_AND_ACTUAL_PUBLIC_APPROVED_SOURCE_METADATA',
    indexedStatus: source.status, activeVersion: source.activeVersion,
    question: `According to local company policy ${fixture.code}, what is the refundable equipment deposit and cancellation notice? Cite the policy.`,
    expectedAnswerIncludes: [String(fixture.deposit), String(fixture.notice)], expectedCitationIncludes: [fixture.code],
    forbiddenVisibleValues: [...new Set(forbiddenVisibleValues.filter(value => typeof value === 'string' && value.length > 0))]};
}

export async function qualifyEngage(context, prepared, deployed) {
  const {owner, checkpoints, bootstrap, receipts} = context;
  let tlsPolicy = context.engageTlsPolicy;
  if (context.state) {
    const target = (await read(context.admin, '/api/deployment-provider/target-profiles')).find(row => row.id === TARGET);
    tlsPolicy = validateEngageTlsProfile(privateJson(path.join(context.state, 'lab-tls.private.json')),
      privateJson(path.join(context.state, 'outer-identity.json')), target);
  }
  const origin = engageOrigin(context.engageOrigin, tlsPolicy).origin;
  const shellPreview = engageShellPreview(context.engageShellUrl);
  const phase = context.engagePhase ?? 'activate';
  requireThat(['prepare', 'activate'].includes(phase), 'ENGAGE_PHASE_INVALID', 'Use prepare or activate for the Engage phase.');
  requireThat(checkpoints.value.documentQualification?.status === 'PASS', 'ENGAGE_DOCUMENT_PROOF_REQUIRED',
    'Complete the actual uploaded-document indexing and grounded-answer journey first; POC proof alone is not Engage readiness.');
  requireVerifiedEngageRelease(deployed.release, prepared.brain.id, deployed.source.id);
  const customerId = bootstrap.customerId, runId = checkpoints.value.runId;
  const customer = `/api/platform/customers/${encoded(customerId)}`;
  const selectedId = context.engageRelease ?? checkpoints.value.engageBinding?.releaseId ?? deployed.release.id;
  const releases = await read(owner, `/api/deployments/${encoded(prepared.brain.id)}/releases`);
  const selected = requireVerifiedEngageRelease(releases.find(release => release.id === selectedId), prepared.brain.id, deployed.source.id);
  requireThat(!context.state || context.engageUiReceipt || checkpoints.value.engageUiAdoption,
    'ENGAGE_UI_RECEIPT_REQUIRED', 'The local journey requires the real first-create Console receipt; API app/connection creation is disabled.');
  const adopted = context.engageUiReceipt || checkpoints.value.engageUiAdoption
    ? await adoptEngageUiReceipt(context, prepared.brain.id, origin, releases) : null;
  const consumers = () => read(owner, `${customer}/consumers`);
  const findConsumer = async consumerId => (await consumers()).find(row => row.consumerId === consumerId);
  const connectionReleaseId = adopted?.connection.boundReleaseId ?? checkpoints.value.steps['engage-connection']?.result?.boundReleaseId ?? selected.id;
  const connectionRequest = {deploymentId: prepared.brain.id, targetProfileId: TARGET, releaseId: connectionReleaseId,
    displayName: `Local Engage connection ${runId.slice(0, 8)}`, operationKey: `engage-${runId}-connection`};
  const connection = adopted?.connection ?? await checkpoints.once('engage-connection', connectionRequest,
    () => read(owner, `${customer}/ai-workspaces/connections`, {method: 'POST', body: connectionRequest}),
    async () => {
      const found = (await consumers()).filter(row => row.displayName === connectionRequest.displayName
        && row.customerId === customerId && row.boundDeploymentId === prepared.brain.id
        && row.boundTargetProfileId === TARGET && row.boundReleaseId === connectionReleaseId && row.bindingRevision === 1);
      return found.length === 1 ? found[0] : null;
    });
  requireThat(connection.customerId === customerId && connection.boundDeploymentId === prepared.brain.id
    && connection.boundTargetProfileId === TARGET && connection.boundReleaseId === connectionReleaseId,
  'ENGAGE_CONNECTION_SCOPE_CHANGED', 'The original connection receipt must bind the owned Brain and exact verified release.');
  let consumer = await findConsumer(connection.consumerId);
  requireThat(consumer?.status === 'ACTIVE' && consumer.customerId === customerId && consumer.boundDeploymentId === prepared.brain.id
    && consumer.boundTargetProfileId === TARGET && [connection.boundReleaseId, checkpoints.value.engageBinding?.releaseId].includes(consumer.boundReleaseId),
  'ENGAGE_CONNECTION_MOVED', 'The harness connection was moved or disabled outside this run; no shared assignment is overwritten.');
  const catalogue = await read(owner, '/api/platform/ai-workspaces/catalog');
  const request = engageCreateRequest(catalogue, consumer.consumerId, origin, runId, tlsPolicy);
  const listApps = () => read(owner, `${customer}/ai-workspace-installations`);
  const created = adopted?.installation ?? await checkpoints.once('engage-installation', request,
    () => read(owner, `${customer}/ai-workspace-installations`, {method: 'POST', body: request,
      headers: {'Idempotency-Key': `engage-${runId}-create`}}),
    async () => {
      const found = (await listApps()).filter(app => app.consumerId === consumer.consumerId && app.appSlug === request.appSlug
        && app.appUrl === origin && digest(app.configuration) === digest(request.configuration));
      return found.length === 1 ? found[0] : null;
    });
  const appBase = `${customer}/ai-workspace-installations/${encoded(created.installationId)}`;
  let installation = await read(owner, appBase);
  requireInstallation(installation, customerId, consumer.consumerId, origin);
  if (consumer.boundReleaseId !== selected.id) {
    requireThat(installation.status === 'DRAFT', 'ENGAGE_ACTIVE_BINDING_CHANGE_BLOCKED', 'An active app must not be silently rebound by this qualification harness.');
    const binding = {deploymentId: prepared.brain.id, releaseId: selected.id, targetProfileId: TARGET,
      reason: 'Local Engage qualification: explicitly selected verified release', expectedBindingRevision: consumer.bindingRevision,
      operationKey: `engage-${runId}-${selected.id}`};
    consumer = await checkpoints.once(`engage-binding-${selected.id}`, binding,
      () => read(owner, `${customer}/consumers/${encoded(consumer.consumerId)}/binding`, {method: 'PUT', body: binding}),
      async () => {
        const current = await findConsumer(connection.consumerId);
        return current?.boundReleaseId === selected.id && current.boundDeploymentId === prepared.brain.id
          && current.boundTargetProfileId === TARGET && current.bindingRevision === binding.expectedBindingRevision + 1 ? current : null;
      });
  }
  requireThat(consumer.boundReleaseId === selected.id && consumer.boundTargetProfileId === TARGET,
    'ENGAGE_ASSIGNMENT_CHANGED', 'The current consumer must retain the exact selected verified release.');
  checkpoints.value.engageBinding = {consumerId: consumer.consumerId, releaseId: selected.id, targetProfileId: TARGET,
    bindingRevision: consumer.bindingRevision}; checkpoints.save();
  installation = await read(owner, appBase);
  if (phase === 'activate' && installation.domains?.some(domain => domain.hostname === new URL(origin).hostname && domain.status !== 'VERIFIED')) {
    const hostname = new URL(origin).hostname;
    const verifiedDomain = await checkpoints.once('engage-domain-verification', {installationId: installation.installationId, hostname},
      () => read(owner, `${appBase}/domains/${encoded(hostname)}/verify`, {method: 'POST'}));
    requireThat(verifiedDomain.status === 'VERIFIED', 'ENGAGE_DOMAIN_NOT_VERIFIED',
      'The actual owner domain verification did not pass; inspect its retained result without bypassing routing or TLS.');
    installation = await read(owner, appBase);
  }
  const readiness = await read(owner, `${appBase}/readiness`);
  const probeTls = includeApp => {
    privateWrite(receipts, 'engage-tls-input.private.json', {runtimeUrl: readiness.runtimeBaseUrl,
      ...(includeApp ? {appOrigin: origin, installationId: installation.installationId} : {})});
    execFileSync(process.execPath, ['infra/self-hosted/lab/probe-tls.mjs', '--state', context.state, '--input',
      path.join(receipts, 'engage-tls-input.private.json')], {stdio: 'pipe', timeout: 180000});
    return {...tlsPolicy, localProbe: privateJson(path.join(context.state, 'tls-probe.private.json'))};
  };
  if (context.state && phase === 'activate') tlsPolicy = probeTls(false);
  privateWrite(receipts, 'engage-readiness.private.json', {observedAt: new Date().toISOString(), installation, readiness});
  if (installation.status === 'DRAFT' && readiness.ready !== true) {
    const review = adopted?.retainedReview
      ? {retainedUiReview: true, currentReleaseId: selected.id, review: adopted.retainedReview}
      : await read(owner, `${appBase}/deployment-update/review`, {method: 'POST'});
    privateWrite(receipts, 'engage-deployment-update-review.private.json', review);
    // Publication and apply remain explicit owner commands; CORS projection is not a deployed release.
  }
  if (phase === 'prepare') return {status: 'ENGAGE_PREPARED_NOT_ACTIVATED', brainId: prepared.brain.id,
    releaseId: selected.id, installationId: installation.installationId, consumerId: consumer.consumerId,
    appUrl: origin, readinessReady: readiness.ready, blockers: readiness.checks.filter(check => check.status === 'BLOCKED'), receipts};
  requireEngageReadiness(readiness, installation, selected, tlsPolicy);
  const active = await checkpoints.once('engage-activation', {installationId: installation.installationId,
    releaseId: selected.id, assignmentRevision: readiness.assignmentRevision},
  () => read(owner, `${appBase}/activate`, {method: 'POST', headers: {'Idempotency-Key': `engage-${runId}-activate`}}),
  async () => {
    const actual = await read(owner, appBase);
    return actual.status === 'ACTIVE' && actual.ready && actual.releaseId === selected.id ? actual : null;
  });
  requireInstallation(active, customerId, consumer.consumerId, origin);
  requireThat(active.status === 'ACTIVE' && active.releaseId === selected.id && active.ready,
    'ENGAGE_ACTIVATION_NOT_PROVEN', 'Only an actual active app on this exact verified release qualifies as activated.');
  const currentReadiness = requireEngageReadiness(await read(owner, `${appBase}/readiness`), active, selected, tlsPolicy);
  if (context.state) tlsPolicy = probeTls(true);
  const anonymous = new Api(context.apiBase, {receiptDir: path.join(receipts, 'engage-public-api')});
  const publicOptions = {headers: {Origin: origin}};
  const manifest = await read(anonymous, `/api/public/ai-workspace/installations/${encoded(active.installationId)}/manifest`, publicOptions);
  const publicBootstrap = await read(anonymous, '/api/public/ai-workspace/apps/bootstrap', publicOptions);
  requirePublicEngageProjection(manifest, publicBootstrap, active, currentReadiness, origin, tlsPolicy);
  const fixture = qualificationDocument(runId);
  const sourceId = checkpoints.value.documentQualification.sourceId;
  const sourceDetail = await owner.request(`/api/deployments/${encoded(prepared.brain.id)}/targets/${TARGET}/releases/${encoded(selected.id)}/document-knowledge/sources/${encoded(sourceId)}`,
    {expected: [200, 404, 409]});
  const projectionProof = context.state ? {
    approval: privateJson(path.join(receipts, 'engage-public-source-approval.private.json')),
    compiled: await read(owner, `/api/deployments/${encoded(prepared.brain.id)}/versions/${encoded(selected.deploymentVersionId)}/artifacts/ai-knowledge-source-config.json`)
  } : undefined;
  const documentProof = publicDocumentProof(checkpoints.value, sourceDetail.response.ok ? sourceDetail.value : null, fixture,
    [prepared.brain.id, TARGET, selected.id, bootstrap.customerId, prepared.brain.binding?.tenantId, consumer.consumerId],
    {brainId: prepared.brain.id, targetProfileId: TARGET, releaseId: selected.id}, projectionProof);
  const handoff = {schemaVersion: 'loomai-local-engage-browser-handoff-v1', observedAt: new Date().toISOString(),
    installationId: active.installationId, consumerId: consumer.consumerId,
    brainId: prepared.brain.id, targetProfileId: TARGET, releaseId: selected.id, assignmentRevision: currentReadiness.assignmentRevision,
    appUrl: origin, browserRuntimeBaseUrl: currentReadiness.runtimeBaseUrl, shellPreviewUrl: shellPreview.origin,
    shellPreviewIsNotAppOrigin: true, tls: tlsPolicy, manifest, bootstrap: publicBootstrap,
    approvedDocumentProof: checkpoints.value.documentQualification, documentProof,
    expectedGrounding: {sourceId: checkpoints.value.documentQualification.sourceId, policyCode: fixture.code,
      depositGbp: fixture.deposit, noticeHours: fixture.notice,
      question: `According to local company policy ${fixture.code}, what is the refundable equipment deposit and cancellation notice? Cite the policy.`},
    browserVerified: false, publicDocumentApprovalVerified: documentProof.status === 'PASS',
    documentsVerifiedInEngage: false, deskReady: false};
  privateWrite(receipts, 'engage-browser-handoff.private.json', handoff);
  checkpoints.value.engageQualification = {status: 'ACTIVE_VERIFIED_BINDING_BROWSER_PENDING', installationId: active.installationId,
    consumerId: consumer.consumerId, releaseId: selected.id, appUrl: origin}; checkpoints.save();
  return {status: 'ENGAGE_ACTIVE_VERIFIED_BINDING_BROWSER_PENDING', brainId: prepared.brain.id, releaseId: selected.id,
    installationId: active.installationId, consumerId: consumer.consumerId, appUrl: origin, receipts};
}
