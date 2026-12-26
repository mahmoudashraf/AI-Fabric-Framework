import {createHash} from 'node:crypto';

export class EngageProofBlocked extends Error {
  constructor(code, message) { super(message); this.code = code; }
}
const requireThat = (condition, code, message) => { if (!condition) throw new EngageProofBlocked(code, message); };
const text = value => typeof value === 'string' && value.trim().length > 0;
export const sha256 = value => createHash('sha256').update(value).digest('hex');

export function httpsOrigin(value) {
  let url;
  try { url = new URL(value); } catch { /* Reject malformed execution destinations below. */ }
  requireThat(url?.protocol === 'https:' && !url.username && !url.password && !url.search && !url.hash
    && url.pathname === '/' && value === url.origin, 'HTTPS_ORIGIN_REQUIRED', 'An exact approved HTTPS origin is required.');
  return url.origin;
}

function assetOrigin(asset) {
  let url;
  try { url = new URL(asset?.url); } catch { /* An invalid public asset is not executable. */ }
  requireThat(url?.protocol === 'https:' && !url.username && !url.password && !url.search && !url.hash
    && /^sha384-[A-Za-z0-9+/=]+$/.test(asset?.integrity ?? ''), 'ASSET_TRUST_REQUIRED', 'Browser assets need real HTTPS URLs and integrity metadata.');
  return url.origin;
}

export function observedLocalTls(policy, runtimeUrl, appUrl) {
  const probe = policy?.localProbe;
  if (!policy?.installationId || probe?.installationId !== policy.installationId || !probe.observedAt
    || probe.publicDnsTlsTested !== false || !Array.isArray(probe.checks)) return false;
  const checks = [
    ['api', policy.apiOrigin + '/api/platform/installation', 200],
    ['console', 'https://console.' + policy.suffix + '/health', 200],
    ['engage', 'https://' + policy.appsDomain + '/health', 200],
    ['runtime', runtimeUrl + '/actuator/health/readiness', 200]
  ];
  if (appUrl) checks.push(['app-shell', appUrl + '/health', 200], ['app-runtime-config', appUrl + '/runtime-config.js', 200],
    ['app-bootstrap', policy.apiOrigin + '/api/public/ai-workspace/apps/bootstrap', 200]);
  return checks.every(([name, url, status]) => probe.checks.some(check => check.name === name && check.url === url
    && check.status === status && check.chainAndHostnameVerified === true))
    && (!appUrl || probe.checks.some(check => check.name === 'unknown-app' && [403, 404].includes(check.status)
      && check.chainAndHostnameVerified === true));
}

export function publicBinding(handoff, manifest = handoff?.manifest, bootstrap = handoff?.bootstrap) {
  const appOrigin = httpsOrigin(handoff?.appUrl);
  const runtimeOrigin = httpsOrigin(handoff?.browserRuntimeBaseUrl);
  requireThat(['installationId', 'consumerId', 'brainId', 'targetProfileId', 'releaseId', 'assignmentRevision'].every(key => text(handoff?.[key])),
    'BOUND_APP_REQUIRED', 'Use the actual activated-app handoff, including its exact Brain, target, release and assignment.');
  requireThat(manifest?.schemaVersion === 'loomai-ai-workspace-installation-v2'
    && bootstrap?.schemaVersion === 'loomai-ai-workspace-app-bootstrap-v1'
    && manifest.installationId === handoff.installationId && bootstrap.installationId === handoff.installationId
    && manifest.assignmentRevision === handoff.assignmentRevision
    && manifest.delivery?.mode === 'standalone' && manifest.delivery.appUrl === appOrigin
    && bootstrap.delivery?.mode === 'standalone' && bootstrap.delivery.appUrl === appOrigin
    && bootstrap.interactionPolicy === 'public' && bootstrap.authentication?.profileCode === 'none'
    && manifest.authentication?.profileCode === 'none'
    && manifest.connection?.mode === 'public-runtime-anonymous' && manifest.connection.profileCode === 'runtime-anonymous-direct'
    && manifest.connection.runtimeBaseUrl === runtimeOrigin && manifest.workspace?.experiencePack?.code === 'generic-workspace',
  'PUBLIC_BINDING_CHANGED', 'The anonymous standalone bootstrap/manifest must match the exact activated app and verified assignment.');
  const platformOrigin = assetOrigin(bootstrap.installer);
  requireThat([manifest.workspace.asset, manifest.workspace.experiencePack].every(asset => assetOrigin(asset) === platformOrigin),
    'ASSET_ORIGIN_CHANGED', 'The installed assets must retain the registered Platform origin; no CDN or hosted fallback is inferred.');
  requireThat([[bootstrap.installer, handoff.bootstrap.installer], [manifest.workspace.asset, handoff.manifest.workspace.asset],
    [manifest.workspace.experiencePack, handoff.manifest.workspace.experiencePack]]
    .every(([actual, expected]) => actual.url === expected.url && actual.integrity === expected.integrity),
  'ASSET_REVISION_CHANGED', 'The actual public assets must match the reviewed activated-app handoff.');
  requireThat(!handoff.tls || handoff.tls.apiOrigin === platformOrigin && (handoff.tls.routeTlsVerified === true
    && handoff.tls.publicDnsTlsVerified === true || observedLocalTls(handoff.tls, runtimeOrigin, appOrigin)), 'INSTALLATION_TLS_PENDING',
  'The installation-bound TLS receipt is still pending or names a different Platform origin.');
  return {appOrigin, runtimeOrigin, platformOrigin};
}

export function approvedDocument(proof, handoff) {
  // Private POC success does not grant anonymous document publication authority.
  requireThat(proof?.status === 'PASS' && proof.brainId === handoff.brainId && proof.releaseId === handoff.releaseId
    && proof.targetProfileId === handoff.targetProfileId && text(proof.sourceId)
    && proof.publicationStatus === 'PUBLIC_APPROVED' && text(proof.approvedAt) && Number.isFinite(Date.parse(proof.approvedAt))
    && /^[a-f0-9]{64}$/.test(proof.sha256 ?? '') && proof.indexedStatus === 'ACTIVE'
    && Number.isInteger(proof.activeVersion) && proof.activeVersion >= 1,
  'PUBLIC_DOCUMENT_PROOF_REQUIRED', 'Require actual public approval and active indexing receipts for this app release, not a private POC answer.');
  requireThat(text(proof.question) && proof.question.length <= 2000
    && ['expectedAnswerIncludes', 'expectedCitationIncludes'].every(key => Array.isArray(proof[key])
      && proof[key].length > 0 && proof[key].length <= 12 && proof[key].every(value => text(value) && value.length <= 300)),
  'DOCUMENT_ASSERTIONS_REQUIRED', 'The reviewed public fixture must supply its question, factual canaries and citation markers.');
  requireThat(proof.forbiddenVisibleValues === undefined || Array.isArray(proof.forbiddenVisibleValues)
    && proof.forbiddenVisibleValues.length <= 100 && proof.forbiddenVisibleValues.every(value => text(value) && value.length <= 1000),
  'LEAK_FIXTURE_INVALID', 'Known private values must be an explicit bounded fixture list.');
  return proof;
}

function loopbackEndpoint(value, label) {
  let url;
  try { url = new URL(value); } catch { /* Transport credentials/destinations are not guessed. */ }
  requireThat(url?.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)
    && url.port && url.pathname === '/' && !url.username && !url.password && !url.search && !url.hash,
  'LOCAL_TRANSPORT_REQUIRED', `${label} must be an explicit loopback HTTP endpoint without credentials.`);
  return url.origin;
}

export function browserTransport(input = {}, handoff) {
  requireThat(input && typeof input === 'object' && !Array.isArray(input)
    && Object.keys(input).every(key => ['proxyServer', 'cdpEndpoint', 'labSpkiSha256'].includes(key)),
  'UNSUPPORTED_BROWSER_TRANSPORT', 'Only an explicit loopback proxy/CDP endpoint is supported; TLS bypass options are forbidden.');
  requireThat(!(input.proxyServer && input.cdpEndpoint), 'AMBIGUOUS_BROWSER_TRANSPORT',
    'Use either a launched browser proxy or an already prepared browser, not an ignored transport setting.');
  if (input.labSpkiSha256) requireThat(input.proxyServer && !input.cdpEndpoint
    && /^[A-Za-z0-9+/]{43}=$/.test(input.labSpkiSha256) && input.labSpkiSha256 === handoff?.tls?.spkiSha256
    && observedLocalTls(handoff.tls, handoff.browserRuntimeBaseUrl, handoff.appUrl), 'LAB_CERTIFICATE_PIN_REQUIRED',
  'Only the exact installation leaf public-key pin with independently verified CA/hostname probes is allowed in the isolated lab.');
  return {...(input.proxyServer ? {proxyServer: loopbackEndpoint(input.proxyServer, 'Browser proxy')} : {}),
    ...(input.labSpkiSha256 ? {labSpkiSha256: input.labSpkiSha256} : {}),
    ...(input.cdpEndpoint ? {cdpEndpoint: loopbackEndpoint(input.cdpEndpoint, 'Prepared browser')} : {})};
}

export function requireNormalBrowserTls(args, transport = {}) {
  const allowed = transport.labSpkiSha256 ? '--ignore-certificate-errors-spki-list=' + transport.labSpkiSha256 : null;
  requireThat(Array.isArray(args) && !args.some(value => /ignore-certificate-errors|allow-insecure-localhost|disable-web-security/i.test(value)
    && value !== allowed) && (!allowed || args.filter(value => value === allowed).length === 1),
    'BROWSER_TLS_BYPASS', 'The browser must use a genuinely trusted certificate chain, not ignore HTTPS errors or origin enforcement.');
}

function runtimeRoute(value, runtimeOrigin, session = false) {
  let url;
  try { url = new URL(value, runtimeOrigin); } catch { /* Reject undeclared/non-public browser routes below. */ }
  requireThat(text(value) && url?.origin === runtimeOrigin && !url.username && !url.password && !url.search && !url.hash
    && (session ? ['/api/public/chat/session', '/api/public/chat/session/renew'].includes(url.pathname) : url.pathname.startsWith('/api/chat/')),
  'PUBLIC_RUNTIME_ROUTE_REQUIRED', 'Only declared public chat routes and the exact anonymous session/renew endpoints are permitted.');
  return url.pathname;
}

export function requestPolicy(handoff) {
  const binding = publicBinding(handoff);
  const connection = handoff.manifest.connection, routes = connection.routes ?? {};
  const queryPath = runtimeRoute(routes.queryUrl, binding.runtimeOrigin);
  const conversationsPath = routes.conversationsUrl ? runtimeRoute(routes.conversationsUrl, binding.runtimeOrigin) : null;
  const template = routes.conversationMessageUrlTemplate;
  let messageParts = null;
  if (template) {
    requireThat(template.split('{conversationId}').length === 2, 'MESSAGE_ROUTE_INVALID', 'The canonical message route must have exactly one conversation placeholder.');
    const resolved = runtimeRoute(template.replace('{conversationId}', 'PROOF_CONVERSATION'), binding.runtimeOrigin);
    messageParts = resolved.split('PROOF_CONVERSATION');
  }
  const isMessage = pathname => messageParts && pathname.startsWith(messageParts[0]) && pathname.endsWith(messageParts[1])
    && /^[A-Za-z0-9._~%:-]+$/.test(pathname.slice(messageParts[0].length, messageParts[1] ? -messageParts[1].length : undefined));
  const posts = new Set([queryPath,
    ...[connection.anonymousBootstrap?.url, connection.anonymousBootstrap?.renewUrl].filter(Boolean)
      .map(value => runtimeRoute(value, binding.runtimeOrigin, true)),
    ...[routes.suggestionsUrl, conversationsPath].filter(Boolean).map(value => runtimeRoute(value, binding.runtimeOrigin))]);
  const reads = new Set(Object.entries(routes).filter(([key, value]) => typeof value === 'string' && !key.endsWith('Template'))
    .map(([, value]) => runtimeRoute(value, binding.runtimeOrigin)));
  for (const value of posts) reads.add(value);
  return {binding, queryPath, isQuery: (url, method) => url.origin === binding.runtimeOrigin && method === 'POST'
      && (url.pathname === queryPath || Boolean(isMessage(url.pathname))),
    allow(url, method) {
      if (!['https:'].includes(url.protocol) || url.username || url.password) return false;
      if (method === 'OPTIONS' && [binding.appOrigin, binding.runtimeOrigin, binding.platformOrigin].includes(url.origin)) return true;
      if (url.origin === binding.runtimeOrigin && method === 'POST') return posts.has(url.pathname) || Boolean(isMessage(url.pathname));
      if (!['GET', 'HEAD'].includes(method)) return false;
      if (url.origin === binding.runtimeOrigin && (reads.has(url.pathname)
        || Boolean(conversationsPath && url.pathname.startsWith(conversationsPath + '/')))) return true;
      if (url.origin === binding.platformOrigin && url.pathname.startsWith('/api/')) {
        return url.pathname === '/api/public/ai-workspace/apps/bootstrap'
          || url.pathname === `/api/public/ai-workspace/installations/${encodeURIComponent(handoff.installationId)}/manifest`
          || url.pathname.startsWith('/api/public/ai-workspace/assets/') || url.pathname === new URL(handoff.bootstrap.installer.url).pathname;
      }
      if (url.origin === binding.platformOrigin && [handoff.bootstrap.installer, handoff.manifest.workspace.asset,
        handoff.manifest.workspace.experiencePack].some(asset => new URL(asset.url).pathname === url.pathname)) return true;
      return url.origin === binding.appOrigin && !url.pathname.startsWith('/api/');
    }};
}

export function singleQueryGate() {
  let armed = false, count = 0;
  return {arm() { armed = true; }, get count() { return count; },
    accept() { if (!armed || count !== 0) return false; count += 1; return true; }};
}

export function approvedQuestionPayload(payload, question) {
  requireThat(payload && typeof payload === 'object' && !Array.isArray(payload) && payload.query === question
    && (!payload.attachments || Array.isArray(payload.attachments) && payload.attachments.length === 0),
  'UNREVIEWED_QUERY_PAYLOAD', 'Only the reviewed public fixture question, without attached private context, may leave the anonymous browser.');
}

const privateFields = new Set(['password', 'passwordhash', 'apikey', 'providerapikey', 'servicekey', 'privatekey',
  'signingsecret', 'secretvalue', 'systemprompt', 'plannertrace', 'toolarguments', 'providercredentials']);
export function privateFieldPaths(value, path = '$', findings = []) {
  if (Array.isArray(value)) value.forEach((item, index) => privateFieldPaths(item, `${path}[${index}]`, findings));
  else if (value && typeof value === 'object') for (const [key, item] of Object.entries(value)) {
    const next = `${path}.${key}`;
    if (privateFields.has(key.replace(/[-_]/g, '').toLowerCase()) && item !== null && item !== '') findings.push(next);
    privateFieldPaths(item, next, findings);
  }
  return findings;
}

export function noVisibleInternals(value, forbidden) {
  requireThat(typeof value === 'string' && forbidden.every(item => !value.includes(item))
    && !value.includes('-----BEGIN PRIVATE KEY-----') && !value.includes('-----BEGIN RSA PRIVATE KEY-----'),
  'INTERNAL_DETAILS_VISIBLE', 'A known private scope/credential value appeared in public-visible content; raw offending values are not copied to the receipt.');
}

export function documentAnswer(answer, citation, proof) {
  requireThat(typeof answer === 'string' && proof.expectedAnswerIncludes.every(value => answer.includes(value)),
    'APPROVED_FACTS_NOT_OBSERVED', 'The actual new anonymous answer did not contain every reviewed fixture fact. No answer is substituted or retried.');
  requireThat(typeof citation === 'string' && proof.expectedCitationIncludes.every(value => citation.includes(value)),
    'PUBLIC_CITATION_NOT_OBSERVED', 'The visible source evidence did not identify the approved public document.');
}

export function prepareBrowserProof(handoff, documentProof, transport) {
  const binding = publicBinding(handoff);
  const document = approvedDocument(documentProof ?? handoff.documentProof, handoff);
  const forbidden = [...new Set([handoff.consumerId, handoff.brainId, handoff.targetProfileId, handoff.releaseId,
    document.sourceId, document.datasetId, ...(document.forbiddenVisibleValues ?? [])].filter(text))];
  requireThat(privateFieldPaths(handoff.manifest).length === 0 && privateFieldPaths(handoff.bootstrap).length === 0,
    'PUBLIC_CREDENTIAL_FIELD', 'The public bootstrap/manifest contains a private execution field.');
  return {status: 'PENDING_NOT_EXECUTED', browserVerified: false, documentsVerifiedInEngage: false,
    binding, handoff, document, forbidden, transport: browserTransport(transport, handoff),
    policy: requestPolicy(handoff), widths: [1280, 390], modelQueriesPlanned: 1,
    leakageCoverage: 'Exact reviewed private values, explicit credential fields and visible PEM private keys; not a semantic classifier for arbitrary confidential prose.'};
}
