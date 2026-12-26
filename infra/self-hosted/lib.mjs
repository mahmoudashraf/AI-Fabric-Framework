import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {randomBytes, randomUUID} from 'node:crypto';
import {chmodSync, chownSync, existsSync, lstatSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, renameSync, rmdirSync, writeFileSync} from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {isDeepStrictEqual} from 'node:util';
import {validateDatabase,external,databaseEnv,stageDatabase} from './database.mjs';

export const directory = path.dirname(fileURLToPath(import.meta.url));
export const repository = path.resolve(directory, '../..');
export const release = JSON.parse(readFileSync(path.join(directory, 'release.json'), 'utf8'));
export const defaults = {coolify:19800, api:19888, console:19881, realtime:19801, terminal:19802, object:19833, vector:19834, engage:19882};
export const fail = (condition, message) => assert(condition, message);
const hex = () => randomBytes(32).toString('hex');
export const authorityKeys=['AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY','AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY','AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY'];
export const json = value => JSON.stringify(value, null, 2) + '\n';
export const envText = values => Object.entries(values).map(([k,v]) => `${k}=${JSON.stringify(String(v))}`).join('\n') + '\n';
export function readEnv(file) {
  return Object.fromEntries(readFileSync(file, 'utf8').trim().split('\n').map(line => {
    const at = line.indexOf('=');
    return [line.slice(0, at), JSON.parse(line.slice(at + 1))];
  }));
}
export function immutableImage(value, local = false) {
  return typeof value === 'string' && (/^[a-zA-Z0-9][a-zA-Z0-9._/:@-]*@sha256:[a-f0-9]{64}$/.test(value)
    || local && /^sha256:[a-f0-9]{64}$/.test(value));
}
function origin(value, local) {
  const u = new URL(value);
  fail(!u.username && !u.password && u.pathname === '/' && !u.search && !u.hash, 'A public URL must be an origin without credentials or path');
  fail(u.protocol === 'https:' || local && u.protocol === 'http:' && ['127.0.0.1','localhost'].includes(u.hostname), 'Use HTTPS, except loopback lab HTTP');
  return u.origin;
}
export function normalizeConfig(input) {
  const allowed = ['schemaVersion','mode','dockerContext','project','adminEmail','ownerEmail','workspaceName','consoleUrl','apiUrl','engageUrl','publicDomainSuffix','ports','profiles','images','server','isolatedLab','platformDatabase','allowEmbeddedConnector'];
  fail(Object.keys(input).every(k => allowed.includes(k)), 'Unknown installation configuration field');
  fail([1,2].includes(input.schemaVersion) && ['lab','server'].includes(input.mode), 'Expected schemaVersion 1 or 2 and mode lab or server');
  validateDatabase(input);
  fail(input.isolatedLab===undefined || typeof input.isolatedLab==='boolean','isolatedLab must be a boolean');
  fail(input.allowEmbeddedConnector===undefined || typeof input.allowEmbeddedConnector==='boolean','allowEmbeddedConnector must be a boolean');
  const local = input.mode === 'lab' || input.isolatedLab === true;
  if (input.isolatedLab) fail(input.mode === 'server' && process.env.LOOMAI_ISOLATED_LAB === 'true', 'Isolated binding override is only for the whole-server local lab');
  const config = {...input, dockerContext:input.dockerContext ?? (local && !input.isolatedLab ? 'desktop-linux' : 'default'),
    project:input.project ?? 'loomai-self-hosted', ports:{...defaults,...input.ports}, profiles:input.profiles ?? []};
  fail(/^[a-z][a-z0-9-]{2,40}$/.test(config.project), 'Invalid Compose project');
  fail(/^[a-zA-Z0-9_.-]+$/.test(config.dockerContext), 'Invalid Docker context');
  if (input.mode === 'lab') fail(config.dockerContext === 'desktop-linux', 'Local worker lab requires desktop-linux');
  fail(typeof config.adminEmail === 'string' && /^[^\s@'"\\]+@[^\s@'"\\]+\.[^\s@'"\\]+$/.test(config.adminEmail), 'Valid administrator email required');
  fail(typeof config.ownerEmail === 'string' && /^[^\s@'"\\]+@[^\s@'"\\]+\.[^\s@'"\\]+$/.test(config.ownerEmail) && config.ownerEmail.toLowerCase()!==config.adminEmail.toLowerCase(), 'Distinct workspace owner email required');
  fail(typeof config.workspaceName==='string' && config.workspaceName.trim().length>0 && config.workspaceName.length<=120,'Workspace name required');
  config.consoleUrl = origin(config.consoleUrl, local); config.apiUrl = origin(config.apiUrl, local);
  fail(typeof config.publicDomainSuffix === 'string' && /^[a-z0-9]+(?:[.-][a-z0-9]+)*$/.test(config.publicDomainSuffix), 'Company app domain suffix required');
  fail(Object.keys(config.ports).every(k => k in defaults) && Object.values(config.ports).every(v => Number.isInteger(v) && v >= 1024 && v <= 65535), 'Invalid or unknown port');
  fail(new Set(Object.values(config.ports)).size === Object.keys(config.ports).length, 'Ports must be distinct');
  fail(Array.isArray(config.profiles) && config.profiles.every(v => ['object','vector','engage'].includes(v)) && new Set(config.profiles).size === config.profiles.length, 'Unknown or duplicate optional profile');
  if(config.profiles.includes('engage') || config.engageUrl)config.engageUrl=origin(config.engageUrl??(local?`http://127.0.0.1:${config.ports.engage}`:`https://engage.${config.publicDomainSuffix}`),local);
  fail(config.images && Object.keys(config.images).every(k => ['backend','console','worker','engage'].includes(k)), 'Unknown application image input');
  for (const key of ['backend','console']) fail(immutableImage(config.images[key], local), `Immutable ${key} image required`);
  if(config.profiles.includes('engage'))fail(immutableImage(config.images.engage,local),'The Engage profile requires its own immutable application image');
  if (config.mode === 'lab') fail(immutableImage(config.images.worker, true), 'Immutable cached worker image required; see README');
  if (config.mode === 'server') {
    fail(config.server && Object.keys(config.server).every(k => ['address','port','user','privateKeyFile','hostKey'].includes(k)), 'Explicit local server SSH settings required');
    fail(typeof config.server.address==='string' && /^[a-zA-Z0-9.:-]+$/.test(config.server.address) && typeof config.server.user==='string' && /^[a-z_][a-z0-9_-]*$/.test(config.server.user), 'Invalid SSH host or user');
    fail(Number.isInteger(config.server.port) && config.server.port > 0 && config.server.port <= 65535, 'Invalid SSH port');
    fail(path.isAbsolute(config.server.privateKeyFile) && typeof config.server.hostKey === 'string' && config.server.hostKey.startsWith('ssh-ed25519 '), 'Private SSH key path and independently verified Ed25519 host key required');
  }
  return config;
}
export function safeState(value) {
  fail(path.isAbsolute(value), 'Private state path must be absolute');
  const state = path.resolve(value);
  fail(state !== '/' && state !== process.env.HOME && !state.startsWith(repository + path.sep) && state !== repository, 'Private state must be outside the source repository');
  // Refuse symlink redirection at the state boundary; canonical parent handles macOS /tmp and /var aliases.
  if (existsSync(state)) fail(!lstatSync(state).isSymbolicLink() && lstatSync(state).isDirectory(), 'State must be a real directory');
  const parent = path.dirname(state);
  fail(existsSync(parent), 'Create a private parent directory before preparing the installation');
  const canonical = path.join(realpathSync(parent), path.basename(state));
  fail(!canonical.startsWith(realpathSync(repository) + path.sep), 'Private state cannot resolve inside the source repository');
  return canonical;
}
export function privateWrite(state, name, value, exclusive = false) {
  fail(path.basename(name) === name, 'Private file name must be local');
  const target = path.join(state, name);
  if (existsSync(target)) fail(!lstatSync(target).isSymbolicLink() && lstatSync(target).isFile(), 'Private file cannot be a symlink');
  if (exclusive) writeFileSync(target, value, {mode:0o600, flag:'wx'});
  else {
    const temp = path.join(state, `.${name}.${randomUUID()}.tmp`);
    writeFileSync(temp, value, {mode:0o600, flag:'wx'}); renameSync(temp,target);
  }
}
export function run(binary, args, options = {}) {
  const {env:extraEnv={},state,...spawnOptions}=options;
  const env = {...process.env};
  for (const key of ['DOCKER_HOST','DOCKER_CONTEXT','COMPOSE_FILE','COMPOSE_PROFILES','COMPOSE_PROJECT_NAME','COMPOSE_ENV_FILES','COMPOSE_PATH_SEPARATOR']) delete env[key];
  const result = spawnSync(binary, args, {cwd:directory, env:{...env,...extraEnv}, encoding:'utf8', maxBuffer:16*1024*1024, timeout:900000, ...spawnOptions});
  if (result.status !== 0) {
    if (state) privateWrite(state, 'last-command.private.log', String(result.stdout ?? '') + '\n' + String(result.stderr ?? ''));
    throw Error(`Command ${binary} failed (${result.status ?? result.error?.code}); diagnostic output retained privately when available`);
  }
  return String(result.stdout ?? '').trim();
}
export function prepare(configInput, stateInput, validate = () => {}) {
  const config = normalizeConfig(configInput), state = safeState(stateInput);
  fail(config.platformDatabase?.operation!=='attach-existing','Use attach with recovered state, never a new identity');
  if (existsSync(state)) {
    const previous = readInstallation(state);
    // A repeat install must not grant new target permissions to a legacy installation.
    if (config.allowEmbeddedConnector === undefined && previous.config.allowEmbeddedConnector !== undefined)
      config.allowEmbeddedConnector = previous.config.allowEmbeddedConnector;
    validate(config);
    fail(isDeepStrictEqual(previous.config,config), 'Installation inputs changed; ordinary prepare never changes identity, images or credentials');
    ensureAuthority(state);
    return {state, ...previous, repeated:true};
  }
  config.allowEmbeddedConnector ??= true;
  validate(config);
  const stage = mkdtempSync(path.join(path.dirname(state), '.loomai-prepare-')); chmodSync(stage,0o700);
  const identity = {schemaVersion:1, installationId:randomUUID(), release:release.release, createdAt:new Date().toISOString(), config};
  const save = (name, value) => privateWrite(stage,name,value,true);
  const platformPassword=hex(), controllerPassword=hex(), redisPassword=hex(), adminPassword='Aa9!'+hex(), ownerPassword='Aa9!'+hex(), installToken=hex();
  if(external(config))stageDatabase(config.platformDatabase,stage);
  else save('platform-database.env',envText({POSTGRES_DB:'loomai',POSTGRES_USER:'platform',POSTGRES_PASSWORD:platformPassword}));
  save('coolify-database.env',envText({POSTGRES_DB:'coolify',POSTGRES_USER:'coolify',POSTGRES_PASSWORD:controllerPassword}));
  save('redis.env',envText({REDIS_PASSWORD:redisPassword}));
  save('coolify.env',envText({APP_ID:randomBytes(16).toString('hex'),APP_NAME:'LoomAI local Coolify',APP_KEY:'base64:'+randomBytes(32).toString('base64'),
    APP_URL:`http://127.0.0.1:${config.ports.coolify}`,DB_CONNECTION:'pgsql',DB_DATABASE:'coolify',DB_USERNAME:'coolify',DB_PASSWORD:controllerPassword,
    REDIS_PASSWORD:redisPassword,PUSHER_APP_ID:identity.installationId,PUSHER_APP_KEY:hex(),PUSHER_APP_SECRET:hex(),
    ROOT_USERNAME:'LoomAI operator',ROOT_USER_EMAIL:config.adminEmail,ROOT_USER_PASSWORD:'Aa9!'+hex(),AUTOUPDATE:'false',REGISTRY_URL:'ghcr.io'}));
  save('backend.env',envText({SPRING_PROFILES_ACTIVE:'self-hosted',PLATFORM_INSTALLATION_MODE:'SELF_HOSTED',PLATFORM_INSTALLATION_ID:identity.installationId,
    AI_FABRIC_FRAMEWORK_VERSION:release.aiFabricFrameworkVersion,
    PLATFORM_BRAIN_DEFAULT_CONNECTOR_PLACEMENT:config.allowEmbeddedConnector?'EMBEDDED':'SEPARATE',
    ...Object.fromEntries(authorityKeys.map(key=>[key,hex()])),
    ...(external(config)?databaseEnv(config.platformDatabase):{PLATFORM_DB_PASSWORD:platformPassword}),
    PLATFORM_AUTH_ENABLED:true,PLATFORM_SUPABASE_AUTH_ENABLED:false,PLATFORM_SUPABASE_ISSUER:'',PLATFORM_SUPABASE_JWKS_URI:'',PLATFORM_SUPABASE_PROJECT_REF:'',
    PLATFORM_ADMIN_API_KEY:hex(),PLATFORM_OPERATOR_API_KEY:hex(),PLATFORM_BOOTSTRAP_ADMIN_ENABLED:false,PLATFORM_BOOTSTRAP_ADMIN_EMAIL:config.adminEmail,
    PLATFORM_BOOTSTRAP_ADMIN_PASSWORD:adminPassword,PLATFORM_BOOTSTRAP_ADMIN_DISPLAY_NAME:'Installation administrator',
    PLATFORM_AUTH_SESSION_COOKIE_SECURE:config.apiUrl.startsWith('https:'),PLATFORM_CORS_ALLOWED_ORIGINS:config.consoleUrl,PLATFORM_CORS_ALLOW_CREDENTIALS:true,
    PLATFORM_PUBLIC_BASE_URL:config.apiUrl,PLATFORM_ARTIFACT_SIGNING_KEY:hex(),PLATFORM_ASSISTANT_ENCRYPTION_KEY:randomBytes(32).toString('base64'),
    PLATFORM_ASSISTANT_ENABLED:false,PLATFORM_ASSISTANT_CONFIGURED_BRAIN_ENABLED:false,PLATFORM_CORE_SERVICES_ENABLED:false,
    PLATFORM_AI_WORKSPACE_STANDALONE_BASE_DOMAIN:'apps.'+config.publicDomainSuffix,PLATFORM_AI_WORKSPACE_SHOPIFY_BRIDGE_BASE_URL:'',
    PLATFORM_AI_WORKSPACE_ALLOW_LOOPBACK_HTTP:config.mode === 'lab' || !!config.isolatedLab,
    PLATFORM_BOOTSTRAP_SAMPLE_ENABLED:false,PLATFORM_BOOTSTRAP_ECOMMERCE_DEMO_ENABLED:false,LOOMAI_DOCUMENT_STORAGE_ENABLED:false,
    LOOMAI_CUSTOMER_AWS_STORAGE_ENABLED:false,PLATFORM_INSTALLATION_BOOTSTRAP_TOKEN:installToken,
    LOOMAI_INSTALLATION_ENCRYPTION_KEY:randomBytes(32).toString('base64'),LOOMAI_APP_DOMAIN:'apps.'+config.publicDomainSuffix,PLATFORM_UI_BASE_URL:config.consoleUrl}));
  save('console.env',envText({PLATFORM_UI_API_BASE_URL:config.apiUrl,PLATFORM_UI_ENGAGE_FRAME_ORIGINS:config.engageUrl??''}));
  save('engage.env',envText({PLATFORM_API_BASE_URL:config.apiUrl,CONSOLE_FRAME_ANCESTORS:config.consoleUrl}));
  save('vector.env',envText({QDRANT__SERVICE__API_KEY:hex(),QDRANT__TELEMETRY_DISABLED:true}));
  save('s3.json',json({identities:[{name:'installation-storage-admin',credentials:[{accessKey:'loomai'+randomBytes(10).toString('hex'),secretKey:hex()}],actions:['Admin','Read','Write','List','Tagging']}]}));
  save('first-admin.private.json',json({email:config.adminEmail,password:adminPassword,ownerEmail:config.ownerEmail,ownerPassword,workspaceName:config.workspaceName,installToken}));
  mkdirSync(path.join(stage,'documents'),{mode:0o750});
  for(const target of ['dtp-self-hosted-staging','dtp-self-hosted-production']) mkdirSync(path.join(stage,'documents',target),{mode:0o750});
  if(process.getuid?.()===0) for(const dir of ['documents','documents/dtp-self-hosted-staging','documents/dtp-self-hosted-production']) chownSync(path.join(stage,dir),10010,0);
  if (config.mode === 'lab') {
    run('ssh-keygen',['-q','-t','ed25519','-N','','-C','loomai-self-hosted-lab','-f',path.join(stage,'worker-key')]);
    chmodSync(path.join(stage,'worker-key.pub'),0o600);
    save('host.json',json({schemaVersion:1,hostName:'loomai-self-hosted-worker',user:'loomops',sshPort:22,sshAllowedCidrs:['172.16.0.0/12'],
      authorizedKeys:[readFileSync(path.join(stage,'worker-key.pub'),'utf8').trim()],dockerVersion:'27.5.1',dockerAddressPool:'172.30.0.0/16',dockerSubnetSize:24}));
  } else {
    const key = lstatSync(config.server.privateKeyFile);
    fail(key.isFile() && !key.isSymbolicLink() && (key.mode & 0o077) === 0, 'SSH private key must be a private regular file');
    save('worker-key',readFileSync(config.server.privateKeyFile));
  }
  const imageEnv={COOLIFY_IMAGE:release.images.coolify,COOLIFY_POSTGRES_IMAGE:release.images.coolifyPostgres,POSTGRES_IMAGE:release.images.postgres,
    REDIS_IMAGE:release.images.redis,OBJECT_IMAGE:release.images.object,VECTOR_IMAGE:release.images.vector,BACKEND_IMAGE:config.images.backend,
    CONSOLE_IMAGE:config.images.console,ENGAGE_IMAGE:config.images.engage ?? config.images.console,WORKER_IMAGE:config.images.worker ?? '',LOOMAI_PRIVATE_DIR:state,LOOMAI_INSTALLATION_ID:identity.installationId,
    BIND_ADDRESS:config.isolatedLab?'0.0.0.0':'127.0.0.1'};
  for (const [key,value] of Object.entries(config.ports)) imageEnv[key.toUpperCase()+'_PORT']=value;
  if(config.platformDatabase?.labNetwork)imageEnv.DATABASE_LAB_NETWORK=config.platformDatabase.labNetwork;
  save('compose.env',envText(imageEnv)); save('installation.json',json(identity));
  renameSync(stage,state);
  return {state,...identity,repeated:false};
}
export function readInstallation(state) {
  fail((lstatSync(state).mode & 0o077) === 0, 'Private state directory must have mode 0700');
  const file=path.join(state,'installation.json');
  fail(existsSync(file) && !lstatSync(file).isSymbolicLink(), 'Installation identity missing or redirected; do not regenerate over old data');
  const identity=JSON.parse(readFileSync(file,'utf8'));
  fail(identity.schemaVersion===1 && identity.release===release.release, 'Unknown installation schema or release; explicit upgrade qualification required');
  identity.config=normalizeConfig(identity.config);
  const dbFiles=external(identity.config)?['platform-password']:['platform-database.env'];
  for (const name of ['compose.env','backend.env','coolify.env',...dbFiles,'coolify-database.env','redis.env','console.env','engage.env','vector.env','s3.json','worker-key','first-admin.private.json']) {
    const entry=lstatSync(path.join(state,name));
    fail(entry.isFile() && !entry.isSymbolicLink() && (entry.mode & 0o077) === 0, `Private file ${name} must be a private regular file`);
  }
  if(external(identity.config)) {
    const cert=lstatSync(path.join(state,'platform-root.pem'));
    fail(cert.isFile() && !(cert.mode&0o022),'Invalid external CA file');
    const env=readEnv(path.join(state,'backend.env'));
    fail(env.PLATFORM_INSTALLATION_ID===identity.installationId && env.LOOMAI_INSTALLATION_ENCRYPTION_KEY &&
      Object.entries(databaseEnv(identity.config.platformDatabase)).every(([k,v])=>env[k]===v),'External database identity changed');
  }
  return identity;
}
export function replaceLocalImages(state,backend,consoleImage) {
  const identity=readInstallation(state);
  fail(identity.config.isolatedLab===true,'Explicit image replacement is only supported in the isolated development lab');
  fail(immutableImage(backend,true) && immutableImage(consoleImage,true),'Immutable local application IDs required');
  const env=readEnv(path.join(state,'compose.env'));
  identity.config.images={...identity.config.images,backend,console:consoleImage};
  privateWrite(state,'compose.env',envText({...env,BACKEND_IMAGE:backend,CONSOLE_IMAGE:consoleImage}));
  privateWrite(state,'installation.json',json(identity));
}
export function ensureAuthority(state) {
  readInstallation(state);
  const lock=path.join(state,'.authority-lock');
  mkdirSync(lock,{mode:0o700});
  try {
    const env=readEnv(path.join(state,'backend.env')),added=[];
    for(const key of authorityKeys)if(!env[key]){env[key]=hex();added.push(key);}
    if(added.length) {
      privateWrite(state,'backend.env',envText(env));
      privateWrite(state,'authority-generation.private.json',json({observedAt:new Date().toISOString(),generatedLocally:added,loadedByApi:'NOT_YET_OBSERVED'}));
    }
    return added;
  } finally {rmdirSync(lock);}
}
export function useTransferredImages(state,inventory) {
  const identity=readInstallation(state);fail(identity.config.isolatedLab===true,'Local payload pins are only supported in the isolated development lab');
  const env=readEnv(path.join(state,'compose.env'));
  const keys={coolify:'COOLIFY_IMAGE',coolifyPostgres:'COOLIFY_POSTGRES_IMAGE',postgres:'POSTGRES_IMAGE',redis:'REDIS_IMAGE',object:'OBJECT_IMAGE',vector:'VECTOR_IMAGE'};
  for(const record of inventory) {
    fail(immutableImage(record.id,true),'Transferred artifact needs its actual config image ID');
    const kind=Object.keys(keys).find(k=>release.images[k]===record.reference);
    if(kind)env[keys[kind]]=record.id;
  }
  privateWrite(state,'compose.env',envText(env));
  privateWrite(state,'local-dependency-payloads.private.json',json(inventory));
}
export function composeRunner(docker,state,config) {
  const files=['-f',path.join(directory,'compose.yaml')];
  files.push('-f',path.join(directory,external(config)?'compose.external-postgres.yaml':'compose.local-postgres.yaml'));
  if(config.mode==='lab') files.push('-f',path.join(directory,'compose.lab.yaml'));
  if(config.platformDatabase?.labNetwork) files.push('-f',path.join(directory,'compose.external-lab.yaml'));
  // The first install writes the release and proxy overlays after creating the runtime.
  return (...args)=>docker('compose','--env-file',path.join(state,'compose.env'),'-p',config.project,...files,
    ...['release.compose.json','proxy.compose.json'].flatMap(name=>{
      const file=path.join(state,name);
      return existsSync(file)?['-f',file]:[];
    }),
    ...config.profiles.flatMap(p=>['--profile',p]),...args);
}
export function runtime(state) {
  const identity=readInstallation(state), {config}=identity;
  const docker=(...args)=>run('docker',['--context',config.dockerContext,...args],{state});
  const context=JSON.parse(run('docker',['context','inspect',config.dockerContext]))[0];
  fail(context.Endpoints.docker.Host.startsWith('unix://'), 'Refusing a remote Docker endpoint');
  if (!config.isolatedLab && config.mode === 'server') fail(process.platform==='linux','Single-server installation requires Linux; use the isolated local lab on macOS');
  const compose=composeRunner(docker,state,config);
  const container=service=>{
    const ids=compose('ps','-aq',service).split('\n').filter(Boolean);
    fail(ids.length===1,`Expected exactly one owned ${service} container`);
    const info=JSON.parse(docker('inspect',ids[0]))[0];
    fail(info.Config.Labels?.['loomai.installation']===identity.installationId,'Container installation identity mismatch');
    return info;
  };
  const exec=(service,args,options={})=>run('docker',['--context',config.dockerContext,'exec','-i',container(service).Id,...args],{state,...options});
  const ownership=()=>{
    const ids=docker('ps','-aq','--filter','label=com.docker.compose.project='+config.project).split('\n').filter(Boolean);
    for(const id of ids) fail(JSON.parse(docker('inspect',id))[0].Config.Labels?.['loomai.installation']===identity.installationId,'Existing project belongs to another installation');
    for(const kind of ['volume','network']) {
      const names=docker(kind,'ls','-q','--filter','label=com.docker.compose.project='+config.project).split('\n').filter(Boolean);
      for(const name of names) {
        const labels=JSON.parse(docker(kind,'inspect',name))[0].Labels;
        fail(labels?.['loomai.installation']===identity.installationId,'Existing project volume/network is not owned by this installation');
      }
    }
  };
  return {state,identity,config,docker,compose,container,exec,ownership,clientImage:release.postgresClient,
    backend:readEnv(path.join(state,'backend.env')),initialized:existsSync(path.join(state,'bootstrap-response.private.json'))};
}
