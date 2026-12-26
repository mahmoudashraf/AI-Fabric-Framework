import {createPrivateKey,generateKeyPairSync} from 'node:crypto';
import {existsSync,mkdirSync,readFileSync,renameSync} from 'node:fs';
import path from 'node:path';
import {directory,fail,json,privateWrite,run} from '../lib.mjs';
import {publish,signPackage} from '../publish.mjs';
import {readPackage} from '../distribution.mjs';
import {ownedLab} from './owned.mjs';
import {transfer} from './transfer.mjs';

const [state,task,...args]=process.argv.slice(2);
const {exec,docker,server,config}=ownedLab(state);
fail(config.project==='loomai-release-proof','Requires the dedicated empty release lab');
const output=path.join(state,'published');
const keyFile=path.join(state,'release-key.private.pem');
const inner='/var/lib/loomai-install/state';
const send=(file,dest)=>docker('cp',file,server.Id+':'+dest);
if(task==='inject-failure') {
  const {doc}=readPackage('1.1.0',output);
  fail(doc.local && Object.values(doc.images).every(ref=>ref.startsWith('localhost:15000/')),'Use only the loopback registry');
  // The installer image cannot serve a Console. It receives no Docker socket in this service.
  signPackage({...doc,version:'1.2.0',upgradeFrom:['1.1.0'],build:'local-fault-injection',
    images:{...doc.images,console:doc.images.installer}},createPrivateKey(readFileSync(keyFile)),output);
} else if(task==='quarantine') {
  const {doc}=readPackage('1.2.0',output);
  fail(doc.local && doc.build==='local-fault-injection','Not the expected local failure fixture');
  const destination=path.join(state,'fault-fixture');
  mkdirSync(destination,{mode:0o700,recursive:true});
  exec('mkdir','-p','/run/lab/fault-fixture');
  for(const name of ['1.2.0.json','1.2.0.sig']) {
    exec('mv','/run/lab/signed/'+name,'/run/lab/fault-fixture/');
    renameSync(path.join(output,name),path.join(destination,name));
  }
} else if(task==='publish') {
  const [version,previous]=args;
  const inputs={...config.images,runtime:'loomai-self-hosted-runtime:local',installer:'loomai-release-proof-installer:engine'};
  if(previous)Object.assign(inputs,{backend:'loomai-release-proof-backend:next',console:'loomai-release-proof-console:next'});
  if(!existsSync(keyFile))privateWrite(state,path.basename(keyFile),generateKeyPairSync('ed25519').privateKey.export({format:'pem',type:'pkcs8'}),true);
  const key=createPrivateKey(readFileSync(keyFile));
  await publish({version,namespace:'localhost:15000',inputs,upgradeFrom:previous?[previous]:[],
    commit:run('git',['rev-parse','HEAD']),build:'local-uncommitted-'+version,key,output,docker,local:true,
    push:async({id,tag,repo})=>{
      let present=false;
      try{present=exec('docker','image','inspect','--format','{{.Id}}',id)===id;}catch{}
      if(!present)await transfer({images:[id],state,docker,serverId:server.Id});
      exec('docker','tag',id,tag);
      const result=exec('docker','push',tag);
      const digest=result.match(/digest: (sha256:[a-f0-9]{64})/)?.[1];
      fail(digest,'Push failed to return a registry digest');
      const ref=repo+'@'+digest;
      exec('docker','pull','--quiet',ref);
      fail(exec('docker','image','inspect','--format','{{.Id}}',ref)===id,'Published image mismatch');
      return ref;
    }});
} else {
  const current=readPackage('1.0.0',output);
  const installer=current.doc.images.installer;
  const input=JSON.parse(readFileSync(path.join(state,'inner-config.private.json')));
  delete input.images;
  privateWrite(state,'release-input.private.json',json(input));
  send(path.join(state,'release-input.private.json'),'/run/lab/release-input.json');
  exec('mkdir','-p','/run/lab/signed');
  send(output+'/.','/run/lab/signed/');
  const flags=task==='install'?['--config','/run/lab/release-input.json']:[];
  send(path.join(directory,'loomai'),'/run/lab/loomai');
  console.log(exec('env','LOOMAI_INSTALLER_IMAGE='+installer,'LOOMAI_RELEASE_DIR=/run/lab/signed',
    'LOOMAI_SSH_KEY_FILE=/run/lab/installer-key','LOOMAI_STATE='+inner,'LOOMAI_ISOLATED_LAB=true',
    'sh','/run/lab/loomai',task,...args,...flags));
}
