import test from 'node:test';
import assert from 'node:assert/strict';
import {chmodSync,existsSync,lstatSync,mkdirSync,mkdtempSync,readFileSync,readdirSync,rmSync,symlinkSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {envText,json,normalizeConfig,prepare,privateWrite,readEnv} from '../lib.mjs';
import {proxyModel} from '../ingress.mjs';
import {configureEngage,engageConfig,synchronizeHostEngage} from '../lab/engage.mjs';

const image='sha256:'+'b'.repeat(64),engageImage='sha256:'+'e'.repeat(64),url='http://127.0.0.1:19882';
const input=()=>({schemaVersion:1,mode:'lab',project:'loomai-engage-test',adminEmail:'admin@localhost.test',ownerEmail:'owner@localhost.test',
  workspaceName:'Engage test',apiUrl:'http://127.0.0.1:19888',consoleUrl:'http://127.0.0.1:19881',publicDomainSuffix:'localhost',
  profiles:['vector'],images:{backend:image,console:image,worker:image}});
function fixture(t) {
  const previous=process.env.LOOMAI_ISOLATED_LAB;process.env.LOOMAI_ISOLATED_LAB='true';
  t.after(()=>{if(previous===undefined)delete process.env.LOOMAI_ISOLATED_LAB;else process.env.LOOMAI_ISOLATED_LAB=previous;});
  const root=mkdtempSync(path.join(os.tmpdir(),'loomai-engage-test-'));chmodSync(root,0o700);t.after(()=>rmSync(root,{recursive:true,force:true}));
  const state=path.join(root,'inner');prepare(input(),state);
  const identity=JSON.parse(readFileSync(path.join(state,'installation.json'),'utf8'));
  identity.config={...identity.config,mode:'server',isolatedLab:true,dockerContext:'default',server:{address:'172.19.0.2',user:'loomops',port:22,
    privateKeyFile:path.join(state,'worker-key'),hostKey:readFileSync(path.join(state,'worker-key.pub'),'utf8').trim()}};
  delete identity.config.images.worker;privateWrite(state,'installation.json',json(identity));
  return {root,state,identity};
}
const snapshot=state=>new Map(readdirSync(state).filter(n=>lstatSync(path.join(state,n)).isFile()).map(n=>[n,readFileSync(path.join(state,n))]));
function assertPreserved(state,before,except=[]) {
  for(const [name,bytes] of before)if(!except.includes(name))assert.deepEqual(readFileSync(path.join(state,name)),bytes,name);
}
test('enables only Engage, preserves all existing identity and secret values, and does not create receipts',t=>{
  const {state,identity}=fixture(t),before=snapshot(state),backend=readEnv(path.join(state,'backend.env'));
  const result=configureEngage(state,engageImage,url);
  assert(result.configurationOnly);assert.equal(result.servicesStarted,false);assert.equal(result.installationId,identity.installationId);
  const after=JSON.parse(readFileSync(path.join(state,'installation.json'),'utf8'));
  assert.deepEqual({...after,config:identity.config},identity);assert.deepEqual(after.config.profiles,['vector','engage']);
  assert.equal(after.config.images.engage,engageImage);assert.equal(after.config.engageUrl,url);
  assert.deepEqual({...after.config,profiles:identity.config.profiles,images:identity.config.images,engageUrl:undefined},{...identity.config,engageUrl:undefined});
  const updatedBackend=readEnv(path.join(state,'backend.env'));
  for(const [name,value] of Object.entries(backend))assert.equal(updatedBackend[name],value,name);
  assert.equal(updatedBackend.LOOMAI_ENGAGE_BASE_URL,url);assert.equal(updatedBackend.PLATFORM_ASSISTANT_ENABLED,'false');
  assert.equal(readEnv(path.join(state,'compose.env')).ENGAGE_IMAGE,engageImage);
  assert.equal(readEnv(path.join(state,'engage.env')).PLATFORM_API_BASE_URL,identity.config.apiUrl);
  assert.equal(readEnv(path.join(state,'engage.env')).CONSOLE_FRAME_ANCESTORS,identity.config.consoleUrl);
  assert.equal(readEnv(path.join(state,'console.env')).PLATFORM_UI_ENGAGE_FRAME_ORIGINS,url);
  assertPreserved(state,before,['installation.json','compose.env','backend.env','console.env','engage.env']);
  assert(!existsSync(path.join(state,'qualification.private.json')));assert(!existsSync(path.join(state,'bootstrap-response.private.json')));
  for(const name of result.changedFiles)assert.equal(lstatSync(path.join(state,name)).mode&0o777,0o600);
});
test('repeats exactly without rotating authority, duplicating profiles or rewriting unchanged files',t=>{
  const {state}=fixture(t);configureEngage(state,engageImage,url);const before=snapshot(state);
  const result=configureEngage(state,engageImage,url);assert.deepEqual(result.changedFiles,[]);assertPreserved(state,before);
});
test('resumes a partial configuration without regenerating keys',t=>{
  const {state}=fixture(t),original=readFileSync(path.join(state,'installation.json'),'utf8');
  configureEngage(state,engageImage,url);privateWrite(state,'installation.json',original);const backend=readFileSync(path.join(state,'backend.env'));
  const result=configureEngage(state,engageImage,url);assert.deepEqual(result.changedFiles,['installation.json']);
  assert.deepEqual(readFileSync(path.join(state,'backend.env')),backend);
});
test('preserves operator framing origins and unrelated environment settings',t=>{
  const {state}=fixture(t);
  privateWrite(state,'console.env',envText({...readEnv(path.join(state,'console.env')),PLATFORM_UI_ENGAGE_FRAME_ORIGINS:'https://approved.company.test',OPERATOR_VALUE:'keep'}));
  privateWrite(state,'engage.env',envText({...readEnv(path.join(state,'engage.env')),CONSOLE_FRAME_ANCESTORS:'https://console.company.test',OPERATOR_VALUE:'keep'}));
  configureEngage(state,engageImage,url);configureEngage(state,engageImage,url);
  assert.equal(readEnv(path.join(state,'console.env')).PLATFORM_UI_ENGAGE_FRAME_ORIGINS,'https://approved.company.test,'+url);
  assert.equal(readEnv(path.join(state,'engage.env')).CONSOLE_FRAME_ANCESTORS,'https://console.company.test,http://127.0.0.1:19881');
  assert.equal(readEnv(path.join(state,'engage.env')).OPERATOR_VALUE,'keep');
});
test('refuses mutable images, public or mismatched URLs, and silent replacement of an enabled profile',t=>{
  const {state}=fixture(t),before=snapshot(state);
  for(const [ref,origin] of [['demo:latest',url],[engageImage,'http://example.test:19882'],[engageImage,'http://127.0.0.1:19888'],
    [engageImage,url+'/path'],[engageImage,url+'?key=test'],[engageImage,'http://user:pass@127.0.0.1:19882']])assert.throws(()=>configureEngage(state,ref,origin));
  assertPreserved(state,before);configureEngage(state,engageImage,url);const enabled=snapshot(state);
  assert.throws(()=>configureEngage(state,image,url));assertPreserved(state,enabled);
});
test('refuses a concurrent installer command or redirected output without partial writes',t=>{
  const {state}=fixture(t),before=snapshot(state);mkdirSync(path.join(state,'.command-lock'),{mode:0o700});
  assert.throws(()=>configureEngage(state,engageImage,url),/installer command/);rmSync(path.join(state,'.command-lock'),{recursive:true});assertPreserved(state,before);
  const outside=path.join(state,'console.env');rmSync(outside);symlinkSync(path.join(state,'vector.env'),outside);
  assert.throws(()=>configureEngage(state,engageImage,url));assertPreserved(state,before,['console.env']);
});
test('stages the exact existing native proxy route without claiming it is verified',t=>{
  const {state,identity}=fixture(t),network='coolify',suffix='172-19-0-2.sslip.io';
  const previous=proxyModel({identity,config:identity.config,network,suffix,certificateResolver:'letsencrypt'});
  const registration={serverUuid:'unit-server',destinationUuid:'unit-destination',publicDomainSuffix:suffix};
  privateWrite(state,'coolify-registration.private.json',json(registration));
  privateWrite(state,'proxy.compose.json',json(previous.model));
  privateWrite(state,'native-ingress.private.json',json({sameDockerDaemonVerified:true,...registration,dockerNetwork:network,
    certificateResolver:'letsencrypt',privateApiAlias:previous.alias,origins:previous.origins,routeHttpVerified:true,publicDnsTlsVerified:false,checkedAt:'unit-test'}));
  configureEngage(state,engageImage,url);
  const proxy=JSON.parse(readFileSync(path.join(state,'proxy.compose.json'),'utf8'));
  assert.deepEqual(proxy.services.api,previous.model.services.api);assert.equal(proxy.networks.proxy.name,network);assert(proxy.services.engage);
  const record=JSON.parse(readFileSync(path.join(state,'native-ingress.private.json'),'utf8'));
  assert.equal(record.origins.engage,'http://engage.'+suffix);assert.equal(record.routeHttpVerified,false);assert(!('checkedAt' in record));
  assert.equal(record.configurationPending,true);assert.deepEqual(record.pendingServices,['engage']);
  const repeated=configureEngage(state,engageImage,url);assert.deepEqual(repeated.changedFiles,[]);
});
test('rejects a native destination mismatch before any profile writes',t=>{
  const {state}=fixture(t);privateWrite(state,'coolify-registration.private.json',json({serverUuid:'one',destinationUuid:'owned'}));
  privateWrite(state,'native-ingress.private.json',json({sameDockerDaemonVerified:true,serverUuid:'other',destinationUuid:'owned'}));
  const before=snapshot(state);assert.throws(()=>configureEngage(state,engageImage,url));assertPreserved(state,before);
});
test('synchronizes both lab configuration copies without host isolated-mode flags or identity regeneration',t=>{
  const {root,state}=fixture(t),installed=configureEngage(state,engageImage,url),host=path.join(root,'host');mkdirSync(host,{mode:0o700});
  privateWrite(host,'input.json',json(normalizeConfig(input())));privateWrite(host,'inner-config.private.json',json(installed.config));
  privateWrite(host,'outer-identity.json',json({installationId:'unit-outer-identity',project:'loomai-engage-test-server-lab'}));
  const owner=readFileSync(path.join(host,'outer-identity.json'));delete process.env.LOOMAI_ISOLATED_LAB;
  synchronizeHostEngage(host,installed);assert.deepEqual(readFileSync(path.join(host,'outer-identity.json')),owner);
  const outer=JSON.parse(readFileSync(path.join(host,'input.json'),'utf8'));assert.equal(outer.mode,'lab');assert.equal(outer.images.worker,image);
  assert.deepEqual(outer.profiles,['vector','engage']);assert.deepEqual(synchronizeHostEngage(host,installed),[]);
  process.env.LOOMAI_ISOLATED_LAB='true';
  const restart={...outer,mode:'server',isolatedLab:true,dockerContext:'default',server:installed.config.server,images:{...outer.images}};delete restart.images.worker;
  const before=snapshot(state);assert(prepare(restart,state).repeated);assertPreserved(state,before);
});
test('production configuration is not accepted by the lab profile helper',()=>{
  const production={...input(),mode:'server',dockerContext:'default',apiUrl:'https://api.company.test',consoleUrl:'https://console.company.test',
    images:{backend:'example/backend@sha256:'+'a'.repeat(64),console:'example/console@sha256:'+'b'.repeat(64)},
    server:{address:'company.test',user:'operator',port:22,privateKeyFile:'/private/key',hostKey:'ssh-ed25519 unit-test'}};
  assert.throws(()=>engageConfig(production,engageImage,url),/local-lab only/);
});
