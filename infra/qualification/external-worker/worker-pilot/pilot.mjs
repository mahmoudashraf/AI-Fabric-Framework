// Local-only control plane client. Never import a deployment environment or a provider key.
import {spawnSync} from 'node:child_process';
import {readFileSync, writeFileSync, lstatSync, mkdirSync, existsSync} from 'node:fs';
import {request} from 'node:http';
import {resolve, join} from 'node:path';
import {parseEnv, isDeepStrictEqual} from 'node:util';

const [command, directory, ...args] = process.argv.slice(2);
const tools = join(import.meta.dirname, '.build');
const ledger = '/api/admin/provider-budget';
const runs = '/api/worker-runs/v1/runs';
const deploy = 'dep-review-pilot';
const fail = message => { throw new Error(message); };
function requireThat(value, message) { if (!value) fail(message); }
function id(value) {
  requireThat(typeof value === 'string' && /^[A-Za-z0-9_][A-Za-z0-9_.:-]{0,127}$/.test(value), 'Invalid or missing identifier');
  return value;
}
function helper(operation, value) {
  const cp = readFileSync(join(tools, 'cp'), 'utf8').trim();
  const result = spawnSync(join(process.env.JAVA_HOME, 'bin/java'), [
    '-Xmx96m', '-XX:+UseSerialGC', '-XX:TieredStopAtLevel=1', '-XX:ActiveProcessorCount=2',
    '-Djava.awt.headless=true', '-Djdk.net.hosts.file=/dev/null', '-cp', tools + ':' + cp,
    'PilotSupport', operation
  ], {env: {HOME: tools}, input: JSON.stringify(value), encoding: 'utf8', timeout: 15000});
  requireThat(result.status === 0, 'Runtime helper rejected ' + operation + '; check build, bundle/hash, profile and caps');
  try { return JSON.parse(result.stdout); } catch { fail('Invalid Runtime helper output'); }
}
const file = name => resolve(directory, name);
function save(name, value) {
  writeFileSync(file(name), typeof value === 'string' ? value : JSON.stringify(value, null, 2) + '\n',
    {mode: 0o600, flag: 'wx'});
}
function read(path, max = 1_048_576) {
  const stat = lstatSync(path);
  requireThat(stat.isFile() && stat.size <= max, 'Expected a bounded regular file');
  return readFileSync(path, 'utf8');
}
function json(path) {
  const bytes = read(path);
  try { return JSON.parse(bytes); } catch { fail('Malformed pilot JSON'); }
}
function environment(plan, pilot) {
  const {scope} = pilot.allocation.approval;
  const actions = pilot.scopes.filter(s => s.startsWith('action:')).map(s => s.slice(7)).join(',');
  const env = {
    AI_FABRIC_RUNTIME_CUSTOMER_ID: scope.customerId, AI_FABRIC_RUNTIME_DEPLOYMENT_ID: deploy,
    AI_FABRIC_RUNTIME_TENANT_ID: pilot.tenant, LOOMAI_RUNTIME_TARGET_PROFILE_ID: id(scope.targetProfileId),
    PLATFORM_DEPLOYMENT_RELEASE_ID: id(plan.release), PLATFORM_DEPLOYMENT_VERSION_ID: plan.release,
    LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64: plan.base64, LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH: plan.hash,
    AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE: 'VERIFIED_CONTEXT_REQUIRED',
    AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS: pilot.issuer, AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES: pilot.audience,
    AI_FABRIC_RUNTIME_AUTHZ_MODE: 'REMOTE_HTTP',
    LOOMAI_MCP_ENABLED: true, LOOMAI_MCP_DEPLOYMENT_ID: deploy, LOOMAI_MCP_TARGET_PROFILE_ID: scope.targetProfileId,
    AI_EXECUTION_ENABLED: true, AI_EXECUTION_ASYNC_REPOSITORY: 'JDBC', AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA: false,
    AI_EXECUTION_MANIFESTS_ENABLED: true, AI_EXECUTION_CAPABILITIES_REGISTEREDVECTORSPACES: 'document',
    AI_EXECUTION_CAPABILITIES_ALLOWEDACTIONS: actions,
    AI_EXECUTION_CAPABILITIES_REGISTERED_VECTOR_SPACES: 'document', AI_EXECUTION_CAPABILITIES_ALLOWED_ACTIONS: actions,
    LOOMAI_PROVIDER_BUDGET_ENABLED: true, LOOMAI_PROVIDER_BUDGET_ENVIRONMENT: scope.environment,
    LOOMAI_PROVIDER_BUDGET_CREDENTIAL_IDENTITY: scope.credentialIdentity,
    LOOMAI_PROVIDER_BUDGET_RATE_CARD_REFERENCE: scope.rateCardReference,
    LOOMAI_PROVIDER_BUDGET_OUTPUT_CAP_MODE: 'MAX_COMPLETION_TOKENS', LOOMAI_PROVIDER_BUDGET_REASONING_EFFORT: 'NONE',
    AI_PROVIDERS_LLM_PROVIDER: 'openai', AI_PROVIDERS_EMBEDDING_PROVIDER: 'openai',
    OPENAI_ENABLED: true, OPENAI_MODEL: pilot.model, OPENAI_EMBEDDING_MODEL: 'text-embedding-3-small',
    AI_PROVIDERS_OPENAI_MAXTOKENS: pilot.maxOutput, AI_PROVIDERS_ENABLEFALLBACK: false,
    AI_PROVIDERS_OPENAI_MAX_TOKENS: pilot.maxOutput,
    AI_PROVIDERS_GENERATION_MODEL: pilot.model, AI_PROVIDERS_GENERATION_MAXTOKENS: pilot.maxOutput,
    AI_PROVIDERS_ORCHESTRATION_MODEL: pilot.model, AI_PROVIDERS_ORCHESTRATION_MAXTOKENS: pilot.maxOutput
  };
  return Object.entries(env).map(([key, value]) => {
    requireThat(/^[A-Za-z0-9:_.+,/=~-]+$/.test(String(value)), 'Unsafe configuration value: ' + key);
    return key + '=' + value + '\n';
  }).join('');
}
function prepare() {
  const [fixturePath, credentialIdentity, release = 'rel-review-pilot'] = args;
  requireThat(args.length >= 2 && args.length <= 3 && /^sha256:[a-f0-9]{64}$/.test(credentialIdentity),
    'prepare DIR FIXTURE_JSON sha256:RELAY_TOKEN_DIGEST [RELEASE_ID]');
  const fixture = json(fixturePath);
  const env = fixture.runtimeEnv;
  requireThat(env?.LOOMAI_MCP_DEPLOYMENT_ID === deploy && env.AI_FABRIC_RUNTIME_DEPLOYMENT_ID === deploy,
    'WorkerPilotConfig must use dep-review-pilot');
  const plan = {release: id(release), model: process.env.PILOT_REVIEW_MODEL ?? 'gpt-4o-mini', hash: env.LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH,
    base64: env.LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64, credentialIdentity,
    expiresAt: new Date(Date.now() + 2 * 3600_000).toISOString()};
  const pilot = helper('prepare', plan);
  requireThat(fixture.workflow?.contentHash === plan.hash &&
    env.AI_FABRIC_RUNTIME_TENANT_ID === pilot.tenant &&
    env.AI_FABRIC_RUNTIME_CUSTOMER_ID === pilot.allocation.approval.scope.customerId &&
    fixture.draft?.securityConfig?.privateRuntimeAcceptedIssuers === pilot.issuer &&
    fixture.draft?.securityConfig?.privateRuntimeAcceptedAudiences === pilot.audience &&
    env.LOOMAI_MCP_TARGET_PROFILE_ID === pilot.allocation.approval.scope.targetProfileId, 'Compiled target or hash mismatch');
  const config = environment(plan, pilot);
  const bundle = JSON.parse(Buffer.from(plan.base64, 'base64'));
  const catalog = fixture.runtimeActionsConfig;
  requireThat(catalog?.actions?.length === 4 && new Set(catalog.actions.map(a => a.name)).size === 4 &&
    catalog.actions.every(a => {
      const pin = bundle.workerActionPins[a.name];
      return pin && a.enabled === true && a.adapterType === 'mcp-tool' && a.anonymousAllowed === false &&
        a.requiresConfirmation === false && a.execution?.retry?.maxAttempts === 1 &&
        a.accessMode === (a.name === bundle.profiles.find(p => p.id === pilot.specialistId && p.execution === 'EXTERNAL').external.statusAction ? 'READ' : 'WRITE_ONLY') &&
        Object.entries(pin).every(([field, value]) => a.execution.mcp?.[field] === value);
    }), 'Unexpected action catalogue or worker pins');
  for (const name of ['plan.json', 'runtime.env', 'allocation.json', 'store.json', 'ai-actions.yml'])
    requireThat(!existsSync(file(name)), 'Refusing to replace existing pilot state');
  save('runtime.env', config);
  save('ai-actions.yml', catalog);
  save('allocation.json', pilot.allocation);
  save('plan.json', plan);
  return {specialistId: pilot.specialistId, release, hash: plan.hash, expiresAt: plan.expiresAt,
    limits: pilot.allocation.approval.limits, maxElapsedSeconds: pilot.maxElapsedSeconds};
}

// Only the operator-supplied pilot socket or IPv4 loopback port; no URL input, redirects or proxy.
function endpoint() {
  const socketPath = process.env.PILOT_SOCKET;
  const port = process.env.PILOT_PORT;
  if (socketPath && !port && lstatSync(socketPath).isSocket()) return {socketPath};
  if (!socketPath && /^\d{4,5}$/.test(port) && +port >= 1024 && +port <= 65535)
    return {host: '127.0.0.1', port: +port};
  fail('Select exactly one PILOT_SOCKET or PILOT_PORT for the isolated Runtime');
}
function auth() {
  const path = file('worker-auth.env');
  const info = lstatSync(path);
  requireThat(info.uid === process.getuid() && !(info.mode & 0o077), 'Require owner-only worker-auth.env');
  const keys = parseEnv(read(path, 4096));
  const api = keys.AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY;
  const signingKey = keys.AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY;
  requireThat(Object.keys(keys).length === 2 && api !== signingKey &&
    [api, signingKey].every(k => typeof k === 'string' && /^[!-~]{32,512}$/.test(k)),
    'Expected only distinct pilot backend and assertion keys');
  return {api, signingKey};
}
function transport(plan) {
  const address = endpoint();
  const {api, signingKey} = auth();
  return async (operation, path, body, key) => {
    const headers = helper('headers', {operation, signingKey, plan: operation === 'start' ? plan : undefined});
    headers['X-AIFABRIC-RUNTIME-API-KEY'] = api;
    headers.Accept = 'application/json';
    if (key) headers['Idempotency-Key'] = id(key);
    const payload = body && Buffer.from(JSON.stringify(body));
    if (payload) {
      requireThat(payload.length <= 16384, 'Body exceeds worker ingress bound');
      headers['Content-Type'] = 'application/json';
      headers['Content-Length'] = payload.length;
    }
    return new Promise((ok, reject) => {
      const req = request({...address, path, headers, method: payload ? 'POST' : 'GET', agent: false,
        signal: AbortSignal.timeout(45000)}, res => {
        const expected = payload && path.startsWith(runs) ? 202 : 200;
        if (res.statusCode !== expected) {
          res.destroy();
          return reject(new Error(operation + ' returned HTTP ' + res.statusCode + '; no retry'));
        }
        let bytes = 0;
        const chunks = [];
        res.on('data', chunk => {
          if ((bytes += chunk.length) > 2097152) res.destroy(new Error('Oversized response'));
          else chunks.push(chunk);
        });
        res.on('error', () => reject(new Error('Incomplete Runtime response')));
        res.on('end', () => {
          try { ok(JSON.parse(Buffer.concat(chunks))); }
          catch { reject(new Error('Invalid Runtime response')); }
        });
      });
      req.on('error', () => reject(new Error(operation + ' transport failure; outcome unknown, no retry')));
      req.end(payload);
    });
  };
}

function verifyStore(state, allocation) {
  const {approval, runtimeFingerprint} = allocation;
  for (const field of ['customerId', 'deploymentId', 'targetProfileId', 'environment', 'rateCardReference'])
    requireThat(state[field] === approval.scope[field], 'Wrong pilot budget scope: ' + field);
  if (state.state === 'UNINITIALIZED') return;
  requireThat(state.approvalId === approval.id && state.runtimeFingerprint === runtimeFingerprint &&
    typeof state.storeUuid === 'string' && state.storeUuid.length === 36, 'Foreign or replaced allocation');
  if (state.state === 'INITIALIZING') return;
  requireThat(['ACTIVE', 'INITIALIZED'].includes(state.state) && !state.pricingAmendment &&
    isDeepStrictEqual(state.limits, approval.limits) && isDeepStrictEqual(state.effectiveLimits, approval.limits) &&
    Date.parse(state.effectiveExpiresAt) === Date.parse(approval.expiresAt), 'Unexpected limits, pricing or validity');
}
function controlBody() {
  const input = readFileSync(0, 'utf8').trim();
  requireThat(input && input.length <= ({start: 8000, input: 4096, cancel: 2048})[command], 'Missing or oversized stdin');
  return input;
}
function revision(raw) {
  requireThat(/^[1-9]\d{0,9}$/.test(raw) && +raw <= 2147483647, 'Expected an explicit positive revision');
  return +raw;
}
async function client() {
  const plan = json(file('plan.json'));
  const pilot = helper('prepare', plan);
  const allocation = pilot.allocation;
  requireThat(isDeepStrictEqual(allocation, json(file('allocation.json'))) &&
    environment(plan, pilot) === read(file('runtime.env')), 'Pilot files changed');
  const send = transport(plan);
  if (['budget', 'activate', 'ready', 'start'].includes(command)) {
    const state = await send('overview', ledger);
    verifyStore(state, allocation);
    const pinned = existsSync(file('store.json')) ? json(file('store.json')) : null;
    if (pinned) requireThat(pinned.storeUuid === state.storeUuid && pinned.runtimeFingerprint === state.runtimeFingerprint,
      'Store changed; never reinitialize after reset');
    if (command === 'budget') return state;
    const info = (await send('overview', '/api/admin/overview')).workflowAssistance;
    requireThat(info?.entryPoint === 'BUSINESS_CHAT' && info.teamBound === true &&
      info.externalSpecialists?.includes(pilot.specialistId) && info.contentHash === plan.hash &&
      info.workerDrain?.releaseId === plan.release && info.workerDrain.draining === false, 'Wrong or draining release');
    const {approval, runtimeFingerprint} = allocation;
    requireThat(Date.parse(approval.expiresAt) > Date.now() && state.stopped !== true, 'Stopped or expired pilot');
    if (command === 'activate') {
      // Pre-read before issuing any mutations. Retry interrupted initialization only for this exact allocation.
      const receipt = ['UNINITIALIZED', 'INITIALIZING'].includes(state.state)
        ? await send('activate', ledger + '/initialize', allocation) : state;
      requireThat(['INITIALIZED', 'ACTIVE'].includes(receipt.state) && receipt.approvalId === approval.id &&
        receipt.runtimeFingerprint === runtimeFingerprint && typeof receipt.storeUuid === 'string' &&
        receipt.storeUuid.length === 36, 'Wrong initialization receipt');
      const activation = {approvalId: approval.id, storeUuid: receipt.storeUuid, runtimeFingerprint};
      if (!pinned) save('store.json', activation);
      if (receipt.state === 'INITIALIZED') {
        const active = await send('activate', ledger + '/activate', activation);
        requireThat(active.state === 'ACTIVE' && active.storeUuid === activation.storeUuid &&
          active.runtimeFingerprint === runtimeFingerprint, 'Wrong activation receipt');
      }
      const verified = await send('overview', ledger);
      verifyStore(verified, allocation);
      requireThat(verified.state === 'ACTIVE' && verified.stopped === false &&
        verified.storeUuid === activation.storeUuid, 'Ledger did not activate');
      return verified;
    }
    requireThat(pinned && state.state === 'ACTIVE' && state.stopped === false, 'Run activate on a new pilot store first');
    requireThat(info.ready === true && info.workerBound === true && info.autonomousEnabled === true,
      'Runtime not workerBound; check JDBC, registered actions, target, worker host and ledger');
    const {localCheckpointStore, checkpointBlocked} = helper('check', {});
    if (command === 'ready') return {workerBound: true, localCheckpointStore, checkpointBlocked, contentHash: info.contentHash, ...info.workerDrain,
      ledger: state.state, limits: state.effectiveLimits, accountedUsage: state.accountedUsage};
    requireThat(checkpointBlocked === false, localCheckpointStore);
    requireThat(Date.parse(approval.expiresAt) > Date.now() + 1000 * Math.min(900, pilot.maxElapsedSeconds),
      'Not enough ledger validity for the proposed goal');
    const [key, grant, snapshot] = args;
    return send('start', runs, {specialistId: pilot.specialistId, reviewGrantRef: id(grant),
      snapshotRef: id(snapshot), objective: controlBody()}, id(key));
  }
  const [run, keyOrCursor, version, question] = args;
  const path = runs + '/' + id(run);
  switch (command) {
    case 'status': return send('read', path);
    case 'result': return send('read', path + '/result');
    case 'events': return send('read', path + '/events?after=' + encodeURIComponent(keyOrCursor ?? ''));
    case 'input': return send('input', path + '/input', {expectedRevision: revision(version),
      inputRequestId: id(question), answer: controlBody()}, id(keyOrCursor));
    case 'cancel': return send('cancel', path + '/cancel', {expectedRevision: revision(version),
      reason: controlBody()}, id(keyOrCursor));
  }
}

async function main() {
  requireThat(process.versions.node.split('.')[0] === '22', 'Requires Node 22');
  if (command === 'check') return helper('check', {});
  const arity = {prepare: [2, 3], budget: [0], activate: [0], ready: [0], start: [3], status: [1],
    result: [1], events: [1, 2], input: [4], cancel: [3]};
  requireThat(directory && Object.hasOwn(arity, command) && arity[command].includes(args.length),
    'Usage: bash pilot.sh check | COMMAND DIR [arguments]; see README.md');
  if (command === 'prepare') mkdirSync(directory, {recursive: true, mode: 0o700});
  const work = lstatSync(directory);
  requireThat(work.isDirectory() && work.uid === process.getuid() && !(work.mode & 0o077),
    'Use a private, owner-only pilot directory (0700)');
  return command === 'prepare' ? prepare() : client();
}
try {
  console.log(JSON.stringify(await main()));
} catch (error) {
  console.error(error.code ?? error.message);
  process.exitCode = 1;
}
