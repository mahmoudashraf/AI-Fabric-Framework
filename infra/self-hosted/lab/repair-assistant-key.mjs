import {createHash} from 'node:crypto';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {fail} from '../lib.mjs';
import {ownedLab} from './owned.mjs';

export function correctedEncoding(value, sessionCount) {
  fail(typeof value==='string','Assistant key is missing');
  if (/^[A-Za-z0-9+/]{43}=$/.test(value) && Buffer.from(value,'base64').length===32) return value;
  fail(/^[a-f0-9]{64}$/.test(value) && sessionCount===0,
    'Only the original invalid hex encoding with no authoring sessions may be repaired');
  return Buffer.from(value,'hex').toString('base64');
}

export function main(argv=process.argv.slice(2)) {
  fail(argv.length===2&&argv[0]==='--state'&&path.isAbsolute(argv[1]),'Use --state /absolute/private/lab');
  const lab=ownedLab(argv[1]),state='/var/lib/loomai-install/state';
  const count=Number(lab.exec('docker','exec','loomai-self-hosted-platform-postgres-1','sh','-c',
    'exec psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc "$1"','loomai-read',
    'SELECT count(*) FROM platform_authoring_sessions'));
  fail(Number.isSafeInteger(count)&&count>=0,'Authoring session count unavailable');
  const before=JSON.parse(lab.exec('node','--input-type=module','-e',
    "import{readEnv}from'/opt/loomai/lib.mjs';console.log(JSON.stringify(readEnv(process.argv[1]).PLATFORM_ASSISTANT_ENCRYPTION_KEY));",state+'/backend.env'));
  const after=correctedEncoding(before,count);
  if(after===before){console.log('Assistant key already has the required encoding.');return;}
  const fingerprint=createHash('sha256').update(before).digest('hex');
  const code=`import{existsSync,mkdirSync,readFileSync,rmdirSync}from'node:fs';
import{createHash}from'node:crypto';import{readEnv,envText,privateWrite,readInstallation}from'/opt/loomai/lib.mjs';
const state=process.argv[1],lock=state+'/.command-lock';mkdirSync(lock,{mode:0o700});
try{const identity=readInstallation(state);if(!identity.config.isolatedLab)throw Error('Owned isolated lab only');
const file=state+'/backend.env',raw=readFileSync(file,'utf8'),env=readEnv(file),key=env.PLATFORM_ASSISTANT_ENCRYPTION_KEY;
if(createHash('sha256').update(key).digest('hex')!==process.argv[2])throw Error('Configuration changed');
const backup='before-assistant-key-encoding.env';
if(existsSync(state+'/'+backup)){if(readFileSync(state+'/'+backup,'utf8')!==raw)throw Error('Prior backup differs');}
else privateWrite(state,backup,raw,true);
env.PLATFORM_ASSISTANT_ENCRYPTION_KEY=Buffer.from(key,'hex').toString('base64');
privateWrite(state,'backend.env',envText(env));
privateWrite(state,'assistant-key-encoding-repair.private.json',JSON.stringify({installationId:identity.installationId,
sessionCount:0,encodingOnly:true,newRandomKeyGenerated:false,apiRestartRequired:true,repairedAt:new Date().toISOString()})+'\\n');
}finally{rmdirSync(lock);}`;
  lab.exec('node','--input-type=module','-e',code,state,fingerprint);
  console.log('Corrected only assistant key encoding; original bytes and private backup retained. API restart required.');
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href)main();
