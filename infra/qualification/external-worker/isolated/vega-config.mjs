import {randomBytes} from 'node:crypto';
import {writeFileSync, readFileSync,existsSync} from 'node:fs';
import {resolve} from 'node:path';
const [work, input] = process.argv.slice(2);
process.umask(0o077);
const {workflow, draft}=JSON.parse(readFileSync(input));
if (workflow.entryPoint !== 'BUSINESS_CHAT' && workflow.compiled.entryPoint !== 'BUSINESS_CHAT') throw Error('Not a team bundle');
const fresh=()=>randomBytes(36).toString('base64url');
const token=resolve(work,'vega.token');
if (!existsSync(token)) writeFileSync(token,fresh(),{flag:'wx'});
const keyfile=resolve(work,'test-identity.json');
if(!existsSync(keyfile)) writeFileSync(keyfile,JSON.stringify({
  LOOMAI_DEPLOYMENT_ID:'dep-test', LOOMAI_TENANT_ID:'tenant-test', LOOMAI_CUSTOMER_ID:'customer-test',
  LOOMAI_ASSERTION_AUDIENCE:'dep-test', LOOMAI_ASSERTION_ISSUER:'vega-demo-backend', LOOMAI_RUNTIME_URL:'http://127.0.0.1:18097',
  LOOMAI_TRUSTED_BACKEND_KEY:fresh(), LOOMAI_ASSERTION_SIGNING_KEY:fresh(),
  ACTIONS_CONNECTOR_API_KEY:fresh(), VEGA_SERVICE_SECRET:fresh()
}),{flag:'wx'});
const v=JSON.parse(readFileSync(keyfile));
writeFileSync(resolve(work,'pilot.env'),Object.entries({
  ...v, CONNECTOR_API_KEY:v.ACTIONS_CONNECTOR_API_KEY, VEGA_INTERNAL_KEY:v.VEGA_SERVICE_SECRET,
  CONNECTOR_PORT:18099, VEGA_PORT:18782, VEGA_PILOT_CALLBACK_PORT:18782
}).map(([k,value])=>k+'='+value).join('\n')+'\n');
const config = {
  PORT:'18097','server.address':'127.0.0.1',
  'spring.quartz.properties.org.quartz.scheduler.instanceId':'pilot-vega',
  'spring.datasource.url':'jdbc:h2:mem:vega;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE',
  'spring.jpa.hibernate.ddl-auto':'update',
  'spring.main.allow-circular-references':'false',
  AI_VECTOR_DB_TYPE:'memory', OPENAI_ENABLED:'true', OPENAI_MODEL:'gpt-5.4-mini',
  OPENAI_API_KEY:readFileSync(token,'utf8'), OPENAI_BASE_URL:'http://127.0.0.1:18098/v1',
  AI_SERVICE_FEATURES_ENABLE_EMBEDDINGS:'false',
  AI_FABRIC_RUNTIME_AUTHZ_MODE:'REMOTE_HTTP',
  AUTHZ_BASE_URL:'http://127.0.0.1:18099', AUTHZ_PATH:'/api/authz/check',
  AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY:v.LOOMAI_TRUSTED_BACKEND_KEY,
  AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY:v.LOOMAI_ASSERTION_SIGNING_KEY,
  AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS:v.LOOMAI_ASSERTION_ISSUER,
  AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES:v.LOOMAI_ASSERTION_AUDIENCE,
  AI_FABRIC_RUNTIME_TENANT_ID:v.LOOMAI_TENANT_ID,AI_FABRIC_RUNTIME_DEPLOYMENT_ID:v.LOOMAI_DEPLOYMENT_ID,
  AI_FABRIC_RUNTIME_CUSTOMER_ID:v.LOOMAI_CUSTOMER_ID, PLATFORM_DEPLOYMENT_RELEASE_ID:'rel-private-vega-pilot',
  PLATFORM_DEPLOYMENT_VERSION_ID:'ver-private-vega-pilot',
  'ai.chat.enabled':'true','ai.chat.control.enabled':'true','loomai.conversation-control.enabled':'true',
  'loomai.conversation-handover.callback-signing-secret':fresh(),
  'loomai.conversation-handover.encryption-secret':fresh(),
  'logging.level.ai.fabric':'WARN','logging.level.org.hibernate':'WARN',
  'logging.level.com.ai.fabric.runtime':'INFO',
  ACTIONS_CONNECTOR_BASE_URL:'http://127.0.0.1:18099', ACTIONS_CONNECTOR_API_KEY:v.ACTIONS_CONNECTOR_API_KEY,
  LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64:Buffer.from(JSON.stringify(workflow.compiled)).toString('base64'),
  LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH:workflow.contentHash,
  AI_ACTIONS_CATALOG_PATH:'file:./vega.actions.json',
  'ai.execution.capabilities.allowed-actions':workflow.compiled.profiles[0].allowedActions.join(',')
};
for (const [k,value] of Object.entries(draft.providerConfig.conversationalAutonomy))
  config['ai.orchestration.autonomy.'+k]=String(value);
writeFileSync(resolve(work,'vega.actions.json'),JSON.stringify(draft.actionsConfig));
writeFileSync(resolve(work,'vega.properties'),Object.entries(config).map(([k,v])=>k+'='+v).join('\n')+'\n');
