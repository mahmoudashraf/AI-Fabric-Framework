// Test only: node worker-authz.mjs DIR (worker-pilot prepare output).
// Give both processes a fresh AUTHZ_API_KEY outside the sealed runtime.env.
// Runtime: AUTHZ_BASE_URL=http://127.0.0.1:18099 AUTHZ_PATH=/api/authz/check
// AUTHZ_OUTBOUND_AUTH_TYPE=API_KEY AUTHZ_API_KEY_HEADER=X-AIFABRIC-API-KEY
import {createHash, timingSafeEqual} from 'node:crypto';
import {closeSync, constants, fstatSync, lstatSync, openSync, readFileSync} from 'node:fs';
import {createServer} from 'node:http';
import {join} from 'node:path';
import {pathToFileURL} from 'node:url';
import {parseEnv} from 'node:util';

const identity = {
  deploymentId: 'dep-review-pilot', tenantId: 'ten-review-pilot', customerId: 'cus-review-pilot',
  issuer: 'review-pilot-private', subjectId: 'produs-backend', subjectType: 'TRUSTED_BACKEND',
  callerType: 'TRUSTED_BACKEND', authMode: 'PRIVATE_RUNTIME_BACKEND_MEDIATED'
};
const connection = 'mcp-00000000-0000-4000-8000-000000000082';
const sha256 = value => createHash('sha256').update(value).digest('hex');
const matches = (value, fields) => value !== null && typeof value === 'object' && !Array.isArray(value)
  && Object.entries(fields).every(([key, expected]) => value[key] === expected);
const only = (value, keys) => matches(value, {}) && Object.keys(value).every(k => keys.includes(k));
const exact = (values, expected) => Array.isArray(values) && values.length === expected.length
  && expected.every(v => values.includes(v));

function requirePilot(condition) {
  if (!condition) throw new Error('Invalid isolated worker pilot configuration');
}

export function pilotScopes(env) {
  requirePilot(matches(env, {
    AI_FABRIC_RUNTIME_DEPLOYMENT_ID: identity.deploymentId, AI_FABRIC_RUNTIME_TENANT_ID: identity.tenantId,
    AI_FABRIC_RUNTIME_CUSTOMER_ID: identity.customerId, AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS: identity.issuer,
    AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES: identity.deploymentId, AI_FABRIC_RUNTIME_AUTHZ_MODE: 'REMOTE_HTTP',
    AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE: 'VERIFIED_CONTEXT_REQUIRED', LOOMAI_RUNTIME_TARGET_PROFILE_ID: 'dtp-test',
    LOOMAI_MCP_DEPLOYMENT_ID: identity.deploymentId, LOOMAI_MCP_TARGET_PROFILE_ID: 'dtp-test', LOOMAI_MCP_ENABLED: 'true'
  }));
  const bytes = Buffer.from(env.LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64, 'base64');
  requirePilot('sha256:' + sha256(bytes) === env.LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH);
  const bundle = JSON.parse(bytes.toString('utf8'));
  const {workerActionPins: pins, profiles} = bundle;
  const profile = profiles.find(p => p.id === 'repository-review' && p.execution === 'EXTERNAL');
  const worker = profile.external;
  requirePilot(matches(bundle, {contractVersion: 'LOOMAI_WORKFLOW_ASSISTANCE_V1',
    entryPoint: 'BUSINESS_CHAT', defaultProfileId: 'manager'})
    && matches(worker, {bindingId: 'pilot', revision: 1, applicationSubject: identity.subjectId})
    && Array.isArray(profiles) && profiles.length === 2
    && matches(profile, {id: 'repository-review', specialistRef: 'workflow-repository-review@1'}));

  // Reproduce WorkerPilotConfig's four generated IDs, not an arbitrary env allowlist.
  const actions = ['start', 'steer', 'status', 'cancel'].map(command => {
    const toolName = 'produs.review.' + command;
    const id = 'mcp_' + sha256(connection + '\n' + toolName).slice(0, 24);
    requirePilot(worker[command + 'Action'] === id && matches(pins[id], {
      connectionId: connection, serverRef: 'mcp_00000000000040008000000000000082',
      connectionRevision: 1, toolName, targetProfileId: 'dtp-test'
    }));
    return id;
  });
  requirePilot(only(pins, actions));
  actions.push('worker_record_proposal');
  requirePilot(exact(profile.allowedActions, actions)
    && exact(env.AI_EXECUTION_CAPABILITIES_ALLOWEDACTIONS.split(','), actions)
    && exact(env.AI_EXECUTION_CAPABILITIES_ALLOWED_ACTIONS.split(','), actions)
    && exact(profile.requiredScopes, ['specialist:' + profile.specialistRef, ...actions.map(a => 'action:' + a)]));
  return profile.requiredScopes;
}

// RemoteHttpEntityAccessPolicy receives an orchestration check, not a binding or
// tool invocation. WorkerRuntime supplies the compiled scopes; ProdUS still checks the grant.
export function allowed(body, scopes, now = Date.now()) {
  const shared = [...Object.keys(identity), 'sessionId', 'grantedScopes'];
  const verified = value => matches(value, identity) && value.sessionId == null && exact(value.grantedScopes, scopes);
  if (!only(body, [...shared, 'contractVersion', 'requestId', 'userId', 'requestedScopes', 'resourceId',
    'operationType', 'requestContext', 'metadata', 'userAttributes', 'compatibilityAliases', 'authContext'])) return false;
  const {authContext: auth, requestContext: context, compatibilityAliases: aliases} = body;
  return matches(body, {contractVersion: 'AUTH_CONTEXT_V1', userId: identity.subjectId,
    resourceId: 'rag:intent', operationType: 'READ'})
    && verified(body) && only(auth, [...shared, 'audiences', 'expiresAt']) && verified(auth)
    && exact(auth.audiences, [identity.deploymentId])
    && typeof auth.expiresAt === 'string' && /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{3})?Z$/.test(auth.expiresAt)
    && Date.parse(auth.expiresAt) > now
    && only(aliases, ['userId']) && aliases.userId === identity.subjectId
    && (body.requestId == null || typeof body.requestId === 'string')
    && exact(body.requestedScopes, []) && only(body.metadata, []) && only(body.userAttributes, [])
    && only(context, ['entryPoint', 'authenticated', 'context', 'purpose', 'timestamp', 'ipAddress'])
    && context.entryPoint === 'RAG_ORCHESTRATOR' && context.authenticated === true
    && ['context', 'purpose', 'timestamp', 'ipAddress'].every(k => context[k] == null || typeof context[k] === 'string');
}

function loadScopes(dir) {
  const privateToOwner = stat => stat.uid === process.getuid() && !(stat.mode & 0o077);
  const parent = lstatSync(dir);
  requirePilot(parent.isDirectory() && privateToOwner(parent));
  const fd = openSync(join(dir, 'runtime.env'), constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const info = fstatSync(fd);
    requirePilot(info.isFile() && privateToOwner(info) && info.size <= 256 * 1024);
    return pilotScopes(parseEnv(readFileSync(fd, 'utf8')));
  } finally {
    closeSync(fd);
  }
}

function listen(scopes, key) {
  const server = createServer({requestTimeout: 5000, headersTimeout: 5000}, async (req, res) => {
    function reply(status, granted = false) {
      res.writeHead(status, {'Content-Type': 'application/json', 'Cache-Control': 'no-store', Connection: 'close'});
      res.end(JSON.stringify({granted}));
    }
    if (req.method !== 'POST' || req.url !== '/api/authz/check') return reply(404);
    const supplied = Buffer.from(req.headers['x-aifabric-api-key'] ?? '');
    if (req.socket.remoteAddress !== '127.0.0.1' || supplied.length !== key.length
        || !timingSafeEqual(supplied, key)) return reply(401);
    if (req.headers['content-type'] !== 'application/json') return reply(415);
    try {
      const chunks = [];
      let size = 0;
      for await (const chunk of req) {
        size += chunk.length;
        if (size > 256 * 1024) return reply(413);
        chunks.push(chunk);
      }
      const body = JSON.parse(new TextDecoder('utf-8', {fatal: true}).decode(Buffer.concat(chunks)));
      reply(200, allowed(body, scopes));
    } catch {
      reply(400);
    }
  });
  server.on('error', () => {
    console.error('Worker authorization listener failed on 127.0.0.1:18099');
    process.exitCode = 1;
  });
  server.listen(18099, '127.0.0.1', () => console.log('Worker authorization ready on 127.0.0.1:18099'));
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const key = process.env.AUTHZ_API_KEY ?? '';
    requirePilot(process.argv.length === 3 && /^[A-Za-z0-9_+/=-]{32,256}$/.test(key));
    listen(loadScopes(process.argv[2]), Buffer.from(key));
  } catch {
    console.error('Usage: node worker-authz.mjs DIR; require private pilot preparation and fresh AUTHZ_API_KEY (32-256 base64 characters)');
    process.exitCode = 1;
  }
}
