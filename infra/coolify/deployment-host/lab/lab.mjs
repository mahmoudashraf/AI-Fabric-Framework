import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {chmodSync,existsSync,mkdirSync,readFileSync,renameSync,writeFileSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const directory=path.dirname(fileURLToPath(import.meta.url));
const privateDir=path.join(os.homedir(),'.codex/private/loomai-deployment-host-lab');
const context='desktop-linux';
const env={...process.env,DOCKER_CONTEXT:context,LOOMAI_HOST_LAB_PRIVATE_DIR:privateDir};
const command=process.argv[2]??'status';
const allowed=new Set(['prepare','up','status','verify','stop','destroy']);
assert(allowed.has(command),'Unknown lab command');
function run(binary,args,{input,quiet=false}={}){
  const r=spawnSync(binary,args,{cwd:directory,env,input,encoding:'utf8',maxBuffer:8*1024*1024,timeout:900000});
  if(r.status!==0){
    if(quiet)writeFileSync(path.join(privateDir,'last-command-error.private.log'),String(r.stdout??'')+'\n'+String(r.stderr??''),{mode:0o600});
    if(!quiet)process.stderr.write(r.stderr??'');
    throw Error(`LAB_COMMAND_FAILED:${binary}:${r.status}`);
  }
  return r.stdout.trim();
}
function compose(...args){return run('docker',['--context',context,'compose','-p','loomai-host-lab','-f',path.join(directory,'compose.yaml'),...args]);}
function container(service){return compose('ps','-q',service);}
function exec(service,args,options){return run('docker',['--context',context,'exec','-i',container(service),...args],options);}
function save(name,value){writeFileSync(path.join(privateDir,name),value,{mode:0o600,flag:'wx'});}
const secret=()=>randomBytes(32).toString('hex');
if(command==='prepare'){
  assert(!existsSync(path.join(privateDir,'coolify.env')),'Lab already prepared; preserve its credentials');
  mkdirSync(privateDir,{recursive:true,mode:0o700});chmodSync(privateDir,0o700);
  run('ssh-keygen',['-q','-t','ed25519','-N','','-C','loomai-isolated-host-lab','-f',path.join(privateDir,'worker-key')]);
  const config={schemaVersion:1,hostName:'loomai-host-lab-worker',user:'loomops',sshPort:22,
    sshAllowedCidrs:['172.16.0.0/12'],authorizedKeys:[readFileSync(path.join(privateDir,'worker-key.pub'),'utf8').trim()],
    dockerVersion:'27.5.1',dockerAddressPool:'172.30.0.0/16',dockerSubnetSize:24};
  save('host.json',JSON.stringify(config,null,2)+'\n');
  const password=secret(),redisPassword=secret();
  save('database.env',`POSTGRES_USER=coolify\nPOSTGRES_DB=coolify\nPOSTGRES_PASSWORD=${password}\n`);
  save('redis.env',`REDIS_PASSWORD=${redisPassword}\n`);
  save('coolify.env',Object.entries({
    APP_ID:randomBytes(16).toString('hex'),APP_NAME:'LoomAI Host Lab',APP_KEY:'base64:'+randomBytes(32).toString('base64'),
    APP_URL:'http://127.0.0.1:18800',DB_CONNECTION:'pgsql',DB_DATABASE:'coolify',DB_USERNAME:'coolify',DB_PASSWORD:password,
    REDIS_PASSWORD:redisPassword,PUSHER_APP_ID:'host-lab',PUSHER_APP_KEY:secret(),PUSHER_APP_SECRET:secret(),
    ROOT_USERNAME:'Local operator',ROOT_USER_EMAIL:'host-lab@localhost.test',ROOT_USER_PASSWORD:'Aa9!'+secret(),
    AUTOUPDATE:'false',REGISTRY_URL:'ghcr.io',
  }).map(([k,v])=>`${k}=${JSON.stringify(v)}`).join('\n')+'\n');
  save('ownership.json',JSON.stringify({project:'loomai-host-lab',dockerContext:context,createdAt:new Date().toISOString()}));
  console.log('Prepared isolated, private lab credentials. No server credentials reused.');
}else{
  assert(existsSync(path.join(privateDir,'ownership.json')),'Prepare the isolated lab first');
  assert.equal(JSON.parse(readFileSync(path.join(privateDir,'ownership.json'),'utf8')).project,'loomai-host-lab');
  if(command==='up'){
    const output=compose('up','-d','--build','--wait','--wait-timeout','360');
    writeFileSync(path.join(privateDir,'compose-up.log'),output,{mode:0o600});
    console.log('Isolated Coolify controller and worker are up. Build log retained privately.');
  }else if(command==='status'){
    console.log(compose('ps'));
  }else if(command==='stop'){
    console.log(compose('stop'));
  }else if(command==='destroy'){
    assert(process.argv.includes('--confirm-destroy-lab-volumes'),'Explicit lab-volume deletion confirmation required');
    console.log(compose('down','--volumes','--remove-orphans'));
    const archive=privateDir+'-archive-'+new Date().toISOString().replaceAll(':','-');
    renameSync(privateDir,archive);
    console.log('Private lab receipts archived; future labs must generate fresh credentials.');
  }else if(command==='verify'){
    await import('./verify.mjs').then(m=>m.verify({privateDir,compose,exec,run,container,context}));
  }
}
