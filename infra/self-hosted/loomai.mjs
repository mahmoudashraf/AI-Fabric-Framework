import {existsSync, mkdirSync, readFileSync, rmdirSync} from 'node:fs';
import net from 'node:net';
import path from 'node:path';
import os from 'node:os';
import {pathToFileURL} from 'node:url';
import {defaults, ensureAuthority, fail, json, prepare, privateWrite, runtime, safeState} from './lib.mjs';
import {appImages,checkLauncher,pull,readPackage,validateConnector,versionPattern} from './distribution.mjs';
import {finishInstall,guard,maintain,managed,preparePackage,showStatus} from './maintenance.mjs';
import {external,initializeExternal,probe} from './database.mjs';
import {attach,recordSchema,verifySchema} from './attach.mjs';

const maintenance=['upgrade','rollback','recover','check-updates','backup','test-restore'];

export function argumentsFor(argv) {
  const [command='status',...rest]=argv, options={};
  fail(['install','prepare','check','start','stop','status','authority','bootstrap','provisioner','register','check-target-pins','verify','attach',...maintenance].includes(command),'Unknown installer command');
  for(let i=0;i<rest.length;i++) {
    const key=rest[i];
    fail(['--config','--state','--infrastructure-only','--version','--checkpoint'].includes(key) && !(key in options),'Unknown or duplicate argument');
    if(key==='--infrastructure-only') options[key]=true;
    else {fail(rest[i+1] && !rest[i+1].startsWith('--'),'Missing argument value');options[key]=rest[++i];}
  }
  fail(!options['--config'] || ['install','prepare','attach'].includes(command),'Configuration inputs are only accepted during prepare/install/attach');
  if(command==='attach')fail(options['--config'],'Attach requires a reviewed database descriptor');
  fail(!options['--infrastructure-only'] || ['install','start','check','verify'].includes(command),'Infrastructure selection is not valid for this command');
  if(options['--version'])fail(['install','upgrade','check-updates'].includes(command) && versionPattern.test(options['--version']) && !options['--infrastructure-only'],'Invalid version selection');
  fail(command!=='upgrade'||options['--version'],'Upgrade requires an exact --version');
  fail(command==='test-restore'?!!options['--checkpoint']:!options['--checkpoint'],'Use --checkpoint only for test-restore');
  return {command,options};
}
async function available(port) {
  return new Promise(resolve=>{
    const server=net.createServer(); server.once('error',()=>resolve(false));
    server.listen(port,'127.0.0.1',()=>server.close(()=>resolve(true)));
  });
}
export async function check(rt,{infrastructureOnly=false}={}) {
  rt.ownership();
  const model=JSON.parse(rt.compose('config','--format','json'));
  if(external(rt.config)) {
    fail(!model.services['platform-postgres'] && !model.volumes?.['platform-db'],'Local database fallback is forbidden');
    probe(rt);
    if(rt.initialized)verifySchema(rt);
  }
  const excluded=infrastructureOnly?['api','console','engage']:[];
  const ids=rt.docker('ps','-q').split('\n').filter(Boolean);
  const running=ids.length?JSON.parse(rt.docker('inspect',...ids)):[];
  for(const [name,service] of Object.entries(model.services)) {
    if(excluded.includes(name)) continue;
    fail(!service.volumes?.some(v=>v.source==='/var/run/docker.sock'),'Host Docker socket must not be mounted');
    for(const binding of service.ports??[]) {
      const occupiers=running.filter(c=>Object.values(c.NetworkSettings.Ports).flatMap(p=>p??[]).some(p=>Number(p.HostPort)===Number(binding.published)));
      for(const c of occupiers)fail(c.Config.Labels?.['loomai.installation']===rt.identity.installationId && c.Config.Labels?.['com.docker.compose.service']===name,`Port ${binding.published} belongs to a different container`);
      if(!occupiers.length)fail(await available(Number(binding.published)),`Port ${binding.published} is already in use`);
    }
    rt.docker('image','inspect',service.image);
  }
  const info=JSON.parse(rt.docker('info','--format','{{json .}}'));
  fail(info.OSType==='linux' && ['x86_64','amd64'].includes(info.Architecture),'Only Linux/amd64 is qualified');
  fail(info.MemoryLimit && info.CpuCfsQuota,'Docker must support memory and CPU limits');
  const result={check:'configuration-and-local-images',passed:true,cpus:info.NCPU,memoryGiB:Math.round(info.MemTotal/1024**3*10)/10,
    capacityWarning:info.NCPU<4||info.MemTotal<8*1024**3,brainCapacityQualified:false,infrastructureOnly};
  console.log(json(result).trim()); return model;
}
export async function main(argv=process.argv.slice(2)) {
  const {command,options}=argumentsFor(argv);
  const state=safeState(options['--state']??path.join(os.homedir(),'.local/share/loomai-self-hosted'));
  let pkg;
  if(['install','prepare'].includes(command)) {
    fail(options['--config'],'An explicit reviewed --config file is required');
    const config=JSON.parse(readFileSync(options['--config'],'utf8'));
    if(options['--version']) {
      pkg=readPackage(options['--version']);checkLauncher(pkg);
      fail(config.mode==='server' && !config.images,'Published releases supply all application images');
      config.images=appImages(pkg.doc,config.profiles??[]);
    }
    const prepared=prepare(config,state,effective=>{if(pkg)validateConnector(effective,pkg.doc);});
    console.log(json({prepared:true,repeated:prepared.repeated,installationId:prepared.installationId,privateState:state}).trim());
    if(command==='prepare') return;
  }
  const rt=runtime(state), lock=path.join(state,'.command-lock');
  fail(!existsSync(lock),'Another installer command is active; inspect it before removing a stale lock');
  mkdirSync(lock,{mode:0o700});
  try {
    rt.ownership();
    guard(rt,command);
    if(command==='attach')return attach(rt,JSON.parse(readFileSync(options['--config'],'utf8')));
    if(maintenance.includes(command))return await maintain(rt,command,options);
    const infrastructureOnly=!!options['--infrastructure-only'];
    if(command==='check') await check(rt,{infrastructureOnly});
    else if(command==='authority')console.log(json({generatedLocally:ensureAuthority(state),apiReloadRequired:true}).trim());
    else if(['install','start'].includes(command)) {
      fail(command!=='install'||!managed(rt)||pkg,'Specify the signed installed release');
      const record=pkg?preparePackage(rt,pkg):null;
      if(pkg)pull(rt,pkg.doc);
      const model=await check(rt,{infrastructureOnly});
      if(external(rt.config) && !infrastructureOnly) {
        if(command==='install')initializeExternal(rt);
        else fail(rt.initialized,'Run install before starting an external installation');
      }
      const services=Object.keys(model.services).filter(s=>!infrastructureOnly||!['api','console','engage'].includes(s));
      rt.compose('up','-d','--no-build','--wait','--wait-timeout','360',...services);
      if(command==='install' && !infrastructureOnly) {
        const {bootstrap,provisioner,register}=await import('./provisioner.mjs');
        await provisioner(rt);await bootstrap(rt);await register(rt);
        if(external(rt.config))recordSchema(rt);
        if(record)await finishInstall(rt,record);
        console.log(json({installation:'LOCAL_TARGETS_REGISTERED',console:rt.config.consoleUrl,workspaceOwnerCredentials:path.join(state,'first-admin.private.json'),
          brainDeployment:'NOT_TESTED',productionQualification:'PENDING'}).trim());
        return;
      }
      console.log(json({started:true,console:rt.config.consoleUrl,api:rt.config.apiUrl,coolify:`http://127.0.0.1:${rt.config.ports.coolify}`,
        firstAdmin:path.join(state,'first-admin.private.json'),bootstrap:'NOT_YET_OBSERVED',brainDeployment:'NOT_TESTED'}).trim());
    } else if(command==='stop') {
      rt.compose('stop','--timeout','45'); console.log('Stopped owned control-plane containers. All volumes and installation secrets retained.');
    } else if(command==='status') {
      showStatus(rt);
      console.log(rt.compose('ps','-a'));
      console.log(json({registrationObserved:existsSync(path.join(state,'registration-response.private.json')),brainDeployment:'NOT_INFERRED_FROM_CONTAINER_STATUS'}).trim());
    } else if(command==='provisioner') {
      const {provisioner}=await import('./provisioner.mjs'); await provisioner(rt);
    } else if(command==='bootstrap') {
      const {bootstrap}=await import('./provisioner.mjs'); await bootstrap(rt);
    } else if(command==='register') {
      fail(existsSync(path.join(state,'coolify-registration.private.json')),'Run provisioner first; real native resource IDs required');
      const {register}=await import('./provisioner.mjs'); await register(rt);
    } else if(command==='check-target-pins') {
      const {verifyTargetDefaults}=await import('./provisioner.mjs');await verifyTargetDefaults(rt);
    } else if(command==='verify') {
      const {verify}=await import('./verify.mjs');await verify(rt,{infrastructureOnly});
    }
  } finally {rmdirSync(lock);}
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href) main().catch(error=>{console.error(error.message);process.exitCode=1;});
