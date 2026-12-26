// node produs-config.mjs DIR FIXTURE   (once, after worker-pilot/pilot.sh prepare)
// Run Runtime from DIR. Keep all three files across restarts. Never source input as shell.
import {createHash, randomBytes} from 'node:crypto';
import {existsSync, lstatSync, readFileSync, writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {isDeepStrictEqual, parseEnv} from 'node:util';

process.umask(0o077);
const [dir, fixturePath] = process.argv.slice(2);
function check(ok, message) { if (!ok) throw Error(message); }
check(process.argv.length === 4 && dir && fixturePath, 'Usage: node produs-config.mjs DIR FIXTURE');
const root = lstatSync(dir);
check(root.isDirectory() && root.uid === process.getuid() && !(root.mode & 0o077), 'Require a private pilot directory');
const file = name => resolve(dir, name);
const outputs = ['produs.properties', 'produs.actions.json', 'worker-auth.env'];
check(!outputs.some(name => existsSync(file(name))), 'Keep the existing pilot files across restarts; refusing to overwrite');

function read(path, max = 1048576) {
  const stat = lstatSync(path);
  check(stat.isFile() && stat.size > 0 && stat.size <= max, 'Expected bounded regular pilot input');
  return readFileSync(path, 'utf8');
}
function line(name) {
  const value = read(file(name), 4096).replace(/\r?\n$/, '');
  check(/^[!-~]+$/.test(value) && !value.includes('${'), 'Expected one printable line in ' + name);
  return value;
}
const digest = data => 'sha256:' + createHash('sha256').update(data).digest('hex');
const fresh = () => randomBytes(36).toString('base64url');
const env = parseEnv(read(file('runtime.env')));
const receiver = parseEnv(read(file('receiver.env'), 65536));
const token = line('produs.token');
const password = line('postgres.pass');
const {workflow, runtimeActionsConfig: catalog, runtimeEnv: published} = JSON.parse(read(fixturePath));
const bytes = Buffer.from(env.LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64, 'base64');
check(digest(bytes) === workflow.contentHash && workflow.contentHash === env.LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH &&
  isDeepStrictEqual(JSON.parse(bytes), workflow.compiled), 'Prepared workflow differs from fixture');
const {entryPoint, workerActionPins: pins, profiles} = workflow.compiled;
const remote = profiles.find(p => p.id === 'repository-review' && p.execution === 'EXTERNAL');
const worker = remote.external;
check(entryPoint === 'BUSINESS_CHAT' && worker.bindingId === 'pilot' && worker.applicationSubject === 'produs-backend' &&
  worker.deliveryUrl === 'https://review.test/api/loomai/worker-runs/v1/bindings/pilot/events' &&
  receiver.PILOT_BINDING_ID === worker.bindingId && receiver.PILOT_APPLICATION_SUBJECT === worker.applicationSubject &&
  receiver.PILOT_WORKER_KEY_ID === worker.workerKeyId && receiver.PILOT_RUNTIME_KEY_ID === worker.deliveryKeyId,
  'Expected the isolated review.test pilot receiver and matching key IDs');

const actions = [...Object.keys(pins), 'worker_record_proposal'].sort();
check(profiles.length === 2 && actions.length === 5 && isDeepStrictEqual(actions, [...remote.allowedActions].sort()) &&
  catalog.actions.length === 4 && new Set(catalog.actions.map(a => a.name)).size === 4,
  'Unexpected worker capability set');
const params = {'produs.review.start': ['instruction'], 'produs.review.steer': ['instruction', 'evidenceRefs'],
  'produs.review.status': [], 'produs.review.cancel': ['reason']};
for (const action of catalog.actions) {
  const pin = pins[action.name];
  const fields = pin && params[pin.toolName];
  check(fields && pin.targetProfileId === env.LOOMAI_MCP_TARGET_PROFILE_ID &&
    Object.entries(pin).every(([k, v]) => action.execution.mcp[k] === v) &&
    action.execution.mcp.schemaDriftPolicy === 'BLOCK_RELEASE' && action.execution.retry.maxAttempts === 1 &&
    action.adapterType === 'mcp-tool' && action.enabled === true && action.requiresConfirmation === false &&
    action.anonymousAllowed === false && action.accessMode === (action.name === worker.statusAction ? 'READ' : 'WRITE_ONLY') &&
    isDeepStrictEqual(action.params.map(p => p.name), fields) &&
    isDeepStrictEqual(action.inputSchema.required ?? [], fields) &&
    isDeepStrictEqual(Object.keys(action.inputSchema.properties).sort(), [...fields].sort()),
    'Expected the pinned Runtime projection, not the full MCP wire catalogue');
}

const secrets = [receiver.PILOT_WORKER_SECRET, receiver.PILOT_RUNTIME_SECRET, receiver.PILOT_BRIDGE_KEY, token];
check(secrets.every(s => typeof s === 'string' && /^[A-Za-z0-9+/_=-]{32,512}$/.test(s)) &&
  new Set(secrets).size === secrets.length && !secrets.includes(receiver.PILOT_MCP_KEY) && !token.startsWith('sk-'),
  'Require distinct disposable receiver, bridge and meter values');
check(env.LOOMAI_PROVIDER_BUDGET_CREDENTIAL_IDENTITY === digest(token), 'Meter token does not match prepared budget');

// Only copy settings from the prepared contract, never an arbitrary Spring environment.
const model = env.OPENAI_MODEL;
check(['gpt-4o-mini','gpt-5.4-mini'].includes(model), 'Unexpected pilot model');
const database = process.env.PILOT_DB ?? (model === 'gpt-5.4-mini' ? 'pilot_comparison' : 'pilot_final');
check(/^pilot_[a-z0-9_]{1,40}$/.test(database), 'Invalid isolated database');
const fixed = {
  AI_FABRIC_RUNTIME_DEPLOYMENT_ID: 'dep-review-pilot', AI_FABRIC_RUNTIME_TENANT_ID: 'ten-review-pilot',
  AI_FABRIC_RUNTIME_CUSTOMER_ID: 'cus-review-pilot', AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE: 'VERIFIED_CONTEXT_REQUIRED',
  AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS: 'review-pilot-private', AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES: 'dep-review-pilot',
  AI_FABRIC_RUNTIME_AUTHZ_MODE: 'REMOTE_HTTP', LOOMAI_MCP_ENABLED: 'true', LOOMAI_MCP_DEPLOYMENT_ID: 'dep-review-pilot',
  LOOMAI_MCP_TARGET_PROFILE_ID: published.LOOMAI_MCP_TARGET_PROFILE_ID,
  LOOMAI_RUNTIME_TARGET_PROFILE_ID: published.LOOMAI_MCP_TARGET_PROFILE_ID,
  AI_EXECUTION_ENABLED: 'true', AI_EXECUTION_ASYNC_REPOSITORY: 'JDBC', AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA: 'false',
  AI_EXECUTION_MANIFESTS_ENABLED: 'true', AI_EXECUTION_CAPABILITIES_REGISTEREDVECTORSPACES: 'document',
  AI_EXECUTION_CAPABILITIES_REGISTERED_VECTOR_SPACES: 'document', AI_EXECUTION_CAPABILITIES_ALLOWEDACTIONS: actions.join(','),
  AI_EXECUTION_CAPABILITIES_ALLOWED_ACTIONS: actions.join(','),
  LOOMAI_PROVIDER_BUDGET_ENABLED: 'true', LOOMAI_PROVIDER_BUDGET_ENVIRONMENT: 'qualification',
  LOOMAI_PROVIDER_BUDGET_OUTPUT_CAP_MODE: 'MAX_COMPLETION_TOKENS', LOOMAI_PROVIDER_BUDGET_REASONING_EFFORT: 'NONE',
  AI_PROVIDERS_LLM_PROVIDER: 'openai', AI_PROVIDERS_EMBEDDING_PROVIDER: 'openai', OPENAI_ENABLED: 'true',
  OPENAI_MODEL: model, OPENAI_EMBEDDING_MODEL: 'text-embedding-3-small',
  AI_PROVIDERS_OPENAI_MAXTOKENS: '4096', AI_PROVIDERS_OPENAI_MAX_TOKENS: '4096', AI_PROVIDERS_ENABLEFALLBACK: 'false',
  AI_PROVIDERS_GENERATION_MODEL: model, AI_PROVIDERS_GENERATION_MAXTOKENS: '4096',
  AI_PROVIDERS_ORCHESTRATION_MODEL: model, AI_PROVIDERS_ORCHESTRATION_MAXTOKENS: '4096'
};
for (const [key, value] of Object.entries(fixed)) check(env[key] === value, 'Unexpected prepared setting: ' + key);
const prepared = {...fixed};
for (const key of ['PLATFORM_DEPLOYMENT_RELEASE_ID', 'PLATFORM_DEPLOYMENT_VERSION_ID',
  'LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64', 'LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH',
  'LOOMAI_PROVIDER_BUDGET_CREDENTIAL_IDENTITY', 'LOOMAI_PROVIDER_BUDGET_RATE_CARD_REFERENCE']) {
  check(env[key] && /^[A-Za-z0-9:_.+,/=~-]+$/.test(env[key]), 'Invalid prepared setting: ' + key);
  prepared[key] = env[key];
}

const auth = {AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY: fresh(), AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY: fresh()};
const connector = 'http://127.0.0.1:18099';
const config = {
  ...prepared, ...auth, PORT: '18097', 'server.address': '127.0.0.1',
  SPRING_DATASOURCE_URL: 'jdbc:postgresql://127.0.0.1:18432/' + database, SPRING_DATASOURCE_USERNAME: 'pilot',
  SPRING_DATASOURCE_PASSWORD: password, SPRING_DATASOURCE_DRIVER_CLASS_NAME: 'org.postgresql.Driver',
  SPRING_FLYWAY_ENABLED: 'true', 'spring.flyway.locations': 'classpath:db/runtime-migration',
  'spring.jpa.hibernate.ddl-auto': 'update', 'spring.main.allow-circular-references': 'false',
  'spring.quartz.properties.org.quartz.scheduler.instanceId': 'pilot-produs',
  'spring.quartz.properties.org.quartz.jobStore.driverDelegateClass': 'org.quartz.impl.jdbcjobstore.PostgreSQLDelegate',
  AI_EXECUTION_ASYNC_ENCRYPTION_SECRET: fresh(), AI_EXECUTION_ASYNC_FINGERPRINT_SECRET: fresh(),
  LOOMAI_WORKER_EVENT_SECRET: JSON.stringify({[remote.id]: receiver.PILOT_WORKER_SECRET}),
  LOOMAI_WORKER_DELIVERY_SECRET: JSON.stringify({[remote.id]: receiver.PILOT_RUNTIME_SECRET}),
  'ai.orchestration.autonomy.enabled': 'true', 'ai.orchestration.autonomy.default-enabled': 'true',
  'ai.orchestration.autonomy.max-actions-per-segment': '8', 'ai.orchestration.autonomy.max-writes-per-segment': '3',
  'ai.orchestration.autonomy.max-model-calls-per-segment': '12', 'ai.orchestration.autonomy.max-corrections-per-segment': '2',
  'ai.orchestration.autonomy.segment-seconds': '90', 'ai.orchestration.autonomy.max-elapsed-seconds': '600',
  'ai.orchestration.autonomy.max-consecutive-no-progress': '4', 'ai.orchestration.autonomy.max-consecutive-planner-failures': '2',
  LOOMAI_MCP_PLATFORM_BASE_URL: 'http://127.0.0.1:18100', LOOMAI_MCP_EXECUTION_API_KEY: receiver.PILOT_BRIDGE_KEY,
  ACTIONS_CONNECTOR_BASE_URL: connector, ACTIONS_CONNECTOR_API_KEY: fresh(), AUTHZ_BASE_URL: connector,
  AUTHZ_PATH: '/api/authz/check', AI_ACTIONS_CATALOG_PATH: 'file:./produs.actions.json',
  'ai.actions.sources[0].path': 'file:./produs.actions.json', 'ai.actions.sources[0].optional': 'false',
  AI_VECTOR_DB_TYPE: 'memory', AI_SERVICE_FEATURES_ENABLE_EMBEDDINGS: 'false', 'ai.indexing.enabled': 'false',
  // Native budget enforcement pins this origin. The networkless pilot must route TLS to its 127.0.0.1:18098 meter.
  OPENAI_API_KEY: token, OPENAI_BASE_URL: 'https://api.openai.com/v1',
  'ai.chat.enabled': 'true', 'ai.chat.control.enabled': 'true', 'loomai.conversation-control.enabled': 'true',
  'loomai.conversation-handover.callback-signing-secret': fresh(), 'loomai.conversation-handover.encryption-secret': fresh(),
  'logging.level.ai.fabric': 'WARN', 'logging.level.org.hibernate': 'WARN', 'logging.level.com.ai.fabric.runtime': 'INFO'
};

// Java properties are not an OS environment: supply canonical keys for Spring binders and conditions too.
for (const key of [
  'spring.datasource.url', 'spring.datasource.driver-class-name', 'spring.datasource.username', 'spring.datasource.password',
  'spring.flyway.enabled', 'ai.execution.enabled', 'ai.execution.manifests.enabled', 'ai.execution.async.repository',
  'ai.execution.async.initialize-schema', 'ai.execution.async.encryption-secret', 'ai.execution.async.fingerprint-secret',
  'ai.execution.capabilities.allowed-actions', 'ai.execution.capabilities.registered-vector-spaces',
  'loomai.mcp.enabled', 'loomai.mcp.platform-base-url', 'loomai.mcp.execution-api-key', 'loomai.mcp.deployment-id',
  'loomai.mcp.target-profile-id', 'loomai.provider-budget.enabled', 'loomai.provider-budget.environment',
  'loomai.provider-budget.credential-identity', 'loomai.provider-budget.rate-card-reference',
  'loomai.provider-budget.output-cap-mode', 'loomai.provider-budget.reasoning-effort', 'ai.providers.openai.max-tokens',
  'ai.providers.generation.model', 'ai.providers.generation.maxTokens', 'ai.providers.orchestration.model',
  'ai.providers.orchestration.maxTokens', 'ai.providers.enableFallback', 'ai.service.features.enable-embeddings'
]) {
  const name = key.toUpperCase().replaceAll(/[.-]/g, '_');
  check(Object.hasOwn(config, name), 'Missing property: ' + key);
  config[key] = config[name];
}
const lines = values => Object.entries(values).map(([k, v]) => k + '=' + v.replaceAll('\\', '\\\\') + '\n').join('');
const files = [lines(config), JSON.stringify(catalog) + '\n', lines(auth)];
for (const [i, name] of outputs.entries()) writeFileSync(file(name), files[i], {mode: 0o600, flag: 'wx'});
