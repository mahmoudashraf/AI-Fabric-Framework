import test from 'node:test';
import assert from 'node:assert/strict';
import {chmodSync,existsSync,lstatSync,mkdtempSync,readFileSync,readdirSync,rmSync,symlinkSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {argumentsFor,check} from '../loomai.mjs';
import {authorityKeys,ensureAuthority,envText,immutableImage,normalizeConfig,prepare,privateWrite,readEnv,readInstallation,release,safeState} from '../lib.mjs';

const image='sha256:'+'a'.repeat(64);
test('new installs default to embedded, standalone stays explicit and repeatable',t=>{
  for(const enabled of [true,false]) {
    const {state}=fixture(t);
    const config=enabled?input():{...input(),allowEmbeddedConnector:false};
    prepare(config,state);
    assert.equal(readInstallation(state).config.allowEmbeddedConnector,enabled);
    assert.equal(readEnv(path.join(state,'backend.env')).PLATFORM_BRAIN_DEFAULT_CONNECTOR_PLACEMENT,
      enabled?'EMBEDDED':'SEPARATE');
    assert.equal(prepare(input(),state).repeated,true);
  }
});
test('legacy installation without a placement does not acquire embedded permission',t=>{
  const {state}=fixture(t);
  prepare(input(),state);
  const legacy=readInstallation(state), env=readEnv(path.join(state,'backend.env'));
  delete legacy.config.allowEmbeddedConnector;
  delete env.PLATFORM_BRAIN_DEFAULT_CONNECTOR_PLACEMENT;
  privateWrite(state,'installation.json',JSON.stringify(legacy));
  privateWrite(state,'backend.env',envText(env));
  assert.equal(prepare(input(),state).config.allowEmbeddedConnector,undefined);
  assert.equal(readEnv(path.join(state,'backend.env')).PLATFORM_BRAIN_DEFAULT_CONNECTOR_PLACEMENT,undefined);
  assert.throws(()=>prepare({...input(),allowEmbeddedConnector:true},state),/inputs changed/);
});
test('reject unsupported default before creating installation state',t=>{
  const {state}=fixture(t);
  assert.throws(()=>prepare(input(),state,config=>{
    if(config.allowEmbeddedConnector)throw Error('incompatible release');
  }),/incompatible release/);
  assert.equal(existsSync(state),false);
});
test('embedded target permission requires a boolean',()=>{
  assert.throws(()=>normalizeConfig({...input(),allowEmbeddedConnector:'true'}),/allowEmbeddedConnector/);
  assert.equal(normalizeConfig({...input(),allowEmbeddedConnector:true}).allowEmbeddedConnector,true);
});
const input=()=>({schemaVersion:1,mode:'lab',dockerContext:'desktop-linux',project:'loomai-test',adminEmail:'admin@localhost.test',ownerEmail:'owner@localhost.test',
  workspaceName:'Local test',consoleUrl:'http://127.0.0.1:19881',apiUrl:'http://127.0.0.1:19888',publicDomainSuffix:'localhost',images:{backend:image,console:image,worker:image}});
function fixture(t){const root=mkdtempSync(path.join(os.tmpdir(),'loomai-installer-test-'));chmodSync(root,0o700);t.after(()=>rmSync(root,{recursive:true,force:true}));return {root,state:path.join(root,'state')};}
test('release dependency references are immutable',()=>{for(const value of Object.values(release.images))assert(immutableImage(value));});
test('mutable image tags are not installation identities',()=>{assert(!immutableImage('demo:latest',true));assert(!immutableImage(image));assert(immutableImage(image,true));});
test('normal configuration uses no optional heavyweight storage profile',()=>{assert.deepEqual(normalizeConfig(input()).profiles,[]);});
test('rejects unknown settings, unsafe project, duplicate ports and invalid profiles',()=>{
  for(const patch of [{extra:1},{project:'../other'},{ports:{api:19881}},{profiles:['unknown']},{profiles:['vector','vector']}])assert.throws(()=>normalizeConfig({...input(),...patch}));
});
test('local lab cannot target a remote Docker context',()=>assert.throws(()=>normalizeConfig({...input(),dockerContext:'production'})));
test('requires separate admin and workspace-owner accounts',()=>assert.throws(()=>normalizeConfig({...input(),ownerEmail:'admin@localhost.test'})));
test('rejects credentials, paths and non-loopback insecure public origins',()=>{
  for(const apiUrl of ['http://example.com','https://user:pass@example.com','https://example.com/path','https://example.com/?secret=x'])assert.throws(()=>normalizeConfig({...input(),apiUrl}));
});
test('whole-server binding exception requires an explicit isolated lab environment',()=>assert.throws(()=>normalizeConfig({...input(),mode:'server',isolatedLab:true})));
test('server mode requires digest-pinned published application artifacts',()=>assert.throws(()=>normalizeConfig({...input(),mode:'server',consoleUrl:'https://console.example.com',apiUrl:'https://api.example.com'})));
test('prepare is idempotent and generates private, independent secrets',t=>{
  const {state}=fixture(t);const first=prepare(input(),state);const env=readEnv(path.join(state,'backend.env'));
  const snapshot=new Map(readdirSync(state).filter(n=>lstatSync(path.join(state,n)).isFile()).map(n=>[n,readFileSync(path.join(state,n))]));
  const again=prepare(input(),state);assert.equal(first.installationId,again.installationId);assert(again.repeated);
  for(const [name,bytes] of snapshot)assert.deepEqual(readFileSync(path.join(state,name)),bytes,name);
  assert.equal(lstatSync(state).mode&0o777,0o700);
  for(const name of snapshot.keys())assert.equal(lstatSync(path.join(state,name)).mode&0o777,0o600,name);
  assert.equal(env.PLATFORM_INSTALLATION_MODE,'SELF_HOSTED');assert.equal(env.SPRING_PROFILES_ACTIVE,'self-hosted');
  assert.equal(env.AI_FABRIC_FRAMEWORK_VERSION,release.aiFabricFrameworkVersion);
  for(const key of authorityKeys)assert.match(env[key],/^[a-f0-9]{64}$/);
  assert.equal(new Set(authorityKeys.map(k=>env[k])).size,3);
  assert.equal(env.PLATFORM_AUTH_ENABLED,'true');assert.equal(env.PLATFORM_SUPABASE_AUTH_ENABLED,'false');assert.equal(env.PLATFORM_BOOTSTRAP_ADMIN_ENABLED,'false');
  assert.equal(Buffer.from(env.LOOMAI_INSTALLATION_ENCRYPTION_KEY,'base64').length,32);
  assert.equal(Buffer.from(env.PLATFORM_ASSISTANT_ENCRYPTION_KEY,'base64').length,32);
  assert.notEqual(env.PLATFORM_ASSISTANT_ENCRYPTION_KEY,env.LOOMAI_INSTALLATION_ENCRYPTION_KEY);
  assert.notEqual(env.PLATFORM_ADMIN_API_KEY,env.PLATFORM_OPERATOR_API_KEY);assert.notEqual(env.PLATFORM_INSTALLATION_BOOTSTRAP_TOKEN,env.PLATFORM_ADMIN_API_KEY);
  const credentials=JSON.parse(readFileSync(path.join(state,'first-admin.private.json'),'utf8'));
  assert.notEqual(credentials.password,credentials.ownerPassword);assert(credentials.password.length<=72);
  for(const target of ['dtp-self-hosted-staging','dtp-self-hosted-production'])assert(existsSync(path.join(state,'documents',target)));
});
test('repeat refuses changed inputs and preserves previous credentials',t=>{
  const {state}=fixture(t);prepare(input(),state);const before=readFileSync(path.join(state,'backend.env'));
  assert.throws(()=>prepare({...input(),adminEmail:'other@localhost.test'},state));assert.deepEqual(readFileSync(path.join(state,'backend.env')),before);
});
test('different installs do not share keys or identity',t=>{
  const {root,state}=fixture(t);const a=prepare(input(),state),b=prepare(input(),path.join(root,'second'));
  assert.notEqual(a.installationId,b.installationId);assert.notEqual(readEnv(path.join(state,'backend.env')).LOOMAI_INSTALLATION_ENCRYPTION_KEY,readEnv(path.join(root,'second/backend.env')).LOOMAI_INSTALLATION_ENCRYPTION_KEY);
});
test('fills only missing runtime bridge keys and never rotates existing authority',t=>{
  const {state}=fixture(t);prepare(input(),state);const original=readEnv(path.join(state,'backend.env'));
  const partial={...original};delete partial[authorityKeys[1]];privateWrite(state,'backend.env',envText(partial));
  assert.deepEqual(ensureAuthority(state),[authorityKeys[1]]);
  const after=readEnv(path.join(state,'backend.env'));assert.equal(after[authorityKeys[0]],original[authorityKeys[0]]);assert.equal(after[authorityKeys[2]],original[authorityKeys[2]]);
  assert.match(after[authorityKeys[1]],/^[a-f0-9]{64}$/);assert.deepEqual(ensureAuthority(state),[]);
});
test('refuses symlinked state and secret files without following them',t=>{
  const {root,state}=fixture(t);prepare(input(),state);symlinkSync(state,path.join(root,'alias'));assert.throws(()=>safeState(path.join(root,'alias')));
  const key=path.join(state,'backend.env');rmSync(key);symlinkSync(path.join(state,'console.env'),key);assert.throws(()=>readInstallation(state));assert.throws(()=>privateWrite(state,'backend.env','bad'));
});
test('refuses readable private credentials',t=>{const {state}=fixture(t);prepare(input(),state);chmodSync(path.join(state,'backend.env'),0o644);assert.throws(()=>readInstallation(state));});
test('refuses lost identity rather than generating over old data',t=>{const {state}=fixture(t);prepare(input(),state);rmSync(path.join(state,'installation.json'));assert.throws(()=>prepare(input(),state));});
test('CLI has no destructive or arbitrary Compose passthrough',()=>{for(const verb of ['destroy','down','prune','reset','delete'])assert.throws(()=>argumentsFor([verb]));assert.throws(()=>argumentsFor(['start','--volumes']));});
test('CLI rejects config changes during lifecycle management',()=>{assert.throws(()=>argumentsFor(['start','--config','x']));assert.throws(()=>argumentsFor(['stop','--infrastructure-only']));assert.throws(()=>argumentsFor(['check','--state','/a','--state','/b']));});
function runtimeForPort(owner='owned') {
  return {identity:{installationId:'owned'},config:{project:'loomai-test'},ownership(){},
    compose(){return JSON.stringify({services:{coolify:{image,ports:[{published:'19800'}]}}});},
    docker(...args){
      if(args[0]==='ps')return 'container';
      if(args[0]==='inspect')return JSON.stringify([{Config:{Labels:{'loomai.installation':owner,'com.docker.compose.service':'coolify'}},NetworkSettings:{Ports:{'8080/tcp':[{HostIp:'0.0.0.0',HostPort:'19800'}]}}}]);
      if(args[0]==='info')return JSON.stringify({OSType:'linux',Architecture:'x86_64',MemoryLimit:true,CpuCfsQuota:true,NCPU:4,MemTotal:8*1024**3});
      return '';
    }};
}
test('repeat check accepts an owned all-interface binding inside the isolated server',async t=>{
  t.mock.method(console,'log',()=>{});await check(runtimeForPort(),{infrastructureOnly:true});
});
test('check rejects the same port on a different installation',async()=>{
  await assert.rejects(check(runtimeForPort('another'),{infrastructureOnly:true}),/different container/);
});
