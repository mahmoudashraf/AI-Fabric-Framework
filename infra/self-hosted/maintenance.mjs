import {chmodSync,existsSync,lstatSync,mkdirSync,readFileSync,unlinkSync} from 'node:fs';
import path from 'node:path';
import {isDeepStrictEqual} from 'node:util';
import {envText,fail,json,privateWrite,readEnv,runtime} from './lib.mjs';
import {appImages,authenticate,candidate,checkLauncher,compatible,inventory,pull} from './distribution.mjs';
import {backup,schema,testRestore} from './checkpoint.mjs';
import {platformBase,request,verifyTargetDefaults} from './provisioner.mjs';
import {verify} from './verify.mjs';

const file='distribution.private.json',pending='maintenance.private.json';
const keys={backend:'BACKEND_IMAGE',console:'CONSOLE_IMAGE',engage:'ENGAGE_IMAGE'};
const services={backend:'api',console:'console',engage:'engage'};
const load=(state,name)=>JSON.parse(readFileSync(path.join(state,name),'utf8'));
const save=(state,name,value)=>privateWrite(state,name,json(value));
const exists=(rt,name)=>existsSync(path.join(rt.state,name));
export const managed=rt=>exists(rt,file);

export function report(rt,record,operation='ready',update=null) {
  const dir=path.join(rt.state,'update-report');
  if(!existsSync(dir))mkdirSync(dir,{mode:0o755});
  fail(lstatSync(dir).isDirectory(),'Unsafe release report directory');
  const status={installationId:rt.identity.installationId,current:record.current.doc.version,
    previous:record.previous?.doc.version??null,candidate:update?.doc.version??null,
    checkedAt:new Date().toISOString(),operation,installedImages:inventory(record.current.doc,rt.config.profiles),
    candidateImages:update?inventory(update.doc,rt.config.profiles):{}};
  save(dir,'status.json',status);
  chmodSync(path.join(dir,'status.json'),0o644);
  return status;
}
export function preparePackage(rt,pkg) {
  if(managed(rt)) {
    const record=readRecord(rt);
    fail(isDeepStrictEqual(record.current,pkg),'Already installed; use upgrade');
    return record;
  }
  fail(!exists(rt,'bootstrap-response.private.json'),'Existing unmanaged installation: do not re-bootstrap');
  const record={installationId:rt.identity.installationId,current:pkg,previous:null};
  report(rt,record,'installing');
  save(rt.state,'release.compose.json',{services:{api:{volumes:[
    {type:'bind',source:path.join(rt.state,'update-report'),target:'/run/loomai-release',read_only:true}
  ]}}});
  save(rt.state,file,record);
  return record;
}
export function readRecord(rt) {
  fail(managed(rt),'A signed installation is required for release management');
  const record=load(rt.state,file);
  fail(record.installationId===rt.identity.installationId,'Installation mismatch');
  authenticate(record.current);checkLauncher(record.current);
  if(record.previous){authenticate(record.previous);compatible(record.previous,record.current);}
  return record;
}
function running(rt,doc) {
  rt.ownership();
  const images=appImages(doc,rt.config.profiles);
  fail(isDeepStrictEqual(rt.identity.config.images,images),'Installed image inventory has drifted');
  const env=readEnv(path.join(rt.state,'compose.env'));
  for(const [key,ref] of Object.entries(images)) {
    const observed=rt.container(services[key]);
    const expected=JSON.parse(rt.docker('image','inspect',ref))[0];
    fail(env[keys[key]]===ref && observed.Image===expected.Id && observed.State.Running &&
      observed.State.Health?.Status==='healthy','Unhealthy or unexpected image: '+key);
  }
}
async function registerRuntime(rt,doc) {
  const [imageRepository,imageDigest]=doc.images.runtime.split('@');
  const headers={'X-PLATFORM-API-KEY':readEnv(path.join(rt.state,'backend.env')).PLATFORM_ADMIN_API_KEY};
  const base='/api/deployment-provider/source-artifacts';
  const call=async(resource,body)=>(await request(rt,platformBase(rt),base+resource,{headers,...(body?{method:'POST',body}:{})})).value;
  const matches=(await call('?serviceName=ai-fabric-runtime')).filter(a=>a.imageRepository===imageRepository
    && a.imageDigest===imageDigest && a.artifactRole==='RUNTIME');
  fail(matches.length<=1,'Ambiguous runtime artifact');
  const artifact=matches[0]??await call('',{serviceName:'ai-fabric-runtime',artifactRole:'RUNTIME',artifactType:'DOCKER_IMAGE',
    imageRepository,imageDigest,imageTag:doc.runtimeTag,capabilityManifest:doc.capabilities,gitCommitSha:doc.commit,buildRunId:doc.build});
  fail(artifact.id && artifact.imageDigest===imageDigest && artifact.imageRepository===imageRepository &&
    artifact.artifactRole==='RUNTIME','Runtime registration mismatch');
  if(!artifact.promotionChannel) {
    const result=await call('/'+encodeURIComponent(artifact.id)+'/promote',{promotionChannel:'staging'});
    fail(result.promotionChannel==='staging','Staging runtime registration failed');
  }
  return artifact.id;
}
async function qualify(rt,doc,expectedSchema) {
  running(rt,doc);
  fail(schema(rt)===expectedSchema,'Migration history changed; automatic downgrade blocked');
  await verify(rt,{login:false});
  await verifyTargetDefaults(rt);
}
export async function finishInstall(rt,record) {
  const dbSchema=schema(rt);
  await qualify(rt,record.current.doc,dbSchema);
  record.artifactId=await registerRuntime(rt,record.current.doc);
  record.schema=dbSchema;
  save(rt.state,file,record);
  report(rt,record);
}
function writeImages(rt,doc) {
  const images=appImages(doc,rt.config.profiles);
  const env=readEnv(path.join(rt.state,'compose.env'));
  for(const [key,ref] of Object.entries(images))env[keys[key]]=ref;
  privateWrite(rt.state,'compose.env',envText(env));
  save(rt.state,'installation.json',{...rt.identity,config:{...rt.config,images}});
}
export function changedServices(from,to,profiles) {
  return Object.keys(appImages(to,profiles)).filter(k=>from.images[k]!==to.images[k]).map(k=>services[k]);
}
async function apply(rt,record,other) {
  const doc=record.current.doc;
  fail(schema(rt)===record.schema,'Unexpected migration history. Recovery requires a reviewed database plan.');
  writeImages(rt,doc);
  const next=runtime(rt.state);
  const changed=changedServices(other.current.doc,doc,rt.config.profiles);
  if(changed.length)next.compose('up','-d','--no-build','--pull','never','--no-deps','--wait','--wait-timeout','360',...changed);
  await qualify(next,doc,record.schema);
  if(!record.artifactId)record.artifactId=await registerRuntime(next,doc);
  save(rt.state,file,record);report(next,record);
  unlinkSync(path.join(rt.state,pending));
  console.log('Verified release '+doc.version+'. Existing Brain releases and data retained.');
}
async function recover(rt) {
  const {before,after}=load(rt.state,pending);
  for(const record of [before,after]) {
    fail(record.installationId===rt.identity.installationId,'Recovery identity mismatch');
    authenticate(record.current);checkLauncher(record.current);
  }
  pull(rt,before.current.doc,{cached:true,all:false});
  await apply(rt,before,after);
}
export async function maintain(rt,command,options) {
  if(command==='recover') {
    fail(exists(rt,pending),'No interrupted update');
    return recover(rt);
  }
  if(command==='backup')return backup(rt);
  if(command==='test-restore')return testRestore(rt,options['--checkpoint']??'');
  const before=readRecord(rt);
  fail(before.schema && before.artifactId,'Complete installation first');
  running(rt,before.current.doc);
  fail(schema(rt)===before.schema,'Database migrations have drifted');
  const rollingBack=command==='rollback';
  const target=rollingBack?before.previous:candidate(before.current,options['--version']);
  if(command==='check-updates') {
    console.log(json(report(rt,before,'ready',target)).trim());return;
  }
  fail(target,'No compatible release available');
  pull(rt,target.doc,{cached:rollingBack,all:false});
  const checkpoint=await backup(rt);
  const after={installationId:before.installationId,current:target,previous:rollingBack?null:before.current,
    schema:before.schema,checkpoint:checkpoint.id};
  save(rt.state,pending,{before,after,checkpoint:checkpoint.id});
  report(rt,before,command);
  try {await apply(rt,after,before);}
  catch(error) {
    console.error('Update failed. Recovering the previous application images without restoring older data.');
    await recover(rt);
    throw error;
  }
}
export function guard(rt,command) {
  if(exists(rt,pending))fail(['recover','status'].includes(command),'Interrupted release: run recover before another operation');
  if(managed(rt) && command!=='status' && command!=='recover')readRecord(rt);
}
export function showStatus(rt) {
  if(managed(rt))console.log(json({release:load(rt.state,file).current.doc.version,recoveryRequired:exists(rt,pending)}).trim());
}
