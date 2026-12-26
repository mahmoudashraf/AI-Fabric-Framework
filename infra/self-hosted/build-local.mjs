import {createHash} from 'node:crypto';
import {copyFileSync,cpSync,existsSync,lstatSync,mkdirSync,mkdtempSync,readFileSync,rmSync,statfsSync} from 'node:fs';
import path from 'node:path';
import {directory,fail,json,privateWrite,repository,run,safeState} from './lib.mjs';

const args=process.argv.slice(2);
fail(args.length===3 && ['backend','runtime','console'].includes(args[0]) && args[1]==='--state','Use build-local.mjs backend|runtime|console --state /absolute/private/lab');
const state=safeState(args[2]);fail(existsSync(state),'Prepare the private lab first');
if(args[0]==='console') {
  const root=path.join(repository,'Platfrom/ui');fail(existsSync(path.join(root,'dist/index.html')),'Build the current Console first');
  const stage=mkdtempSync(path.join(state,'console-build-'));
  try {
    cpSync(path.join(root,'dist'),path.join(stage,'dist'),{recursive:true});copyFileSync(path.join(root,'deploy/container/server.mjs'),path.join(stage,'server.mjs'));
    copyFileSync(path.join(directory,'Dockerfile.console-local'),path.join(stage,'Dockerfile'));
    const output=run('docker',['--context','desktop-linux','build','--pull=false','-t','loomai-self-hosted-console:local',stage],{state});
    privateWrite(state,'console-build.private.log',output);
    const image=JSON.parse(run('docker',['--context','desktop-linux','image','inspect','loomai-self-hosted-console:local'],{state}))[0];
    privateWrite(state,'console-artifact.private.json',json({builtAt:new Date().toISOString(),imageId:image.Id,sourceState:'local-working-tree-not-a-published-release'}));
    console.log('Built current Console assets: '+image.Id);
  } finally {rmSync(stage,{recursive:true,force:true});}
  process.exit(0);
}
if(args[0]==='runtime') {
  const root=path.join(repository,'ai-infrastructure-module/ai-fabric-runtime');
  const connector=path.join(root,'../ai-infrastructure-generic-rest-connector');
  const standalone=path.join(connector,'target/ai-infrastructure-generic-rest-connector-0.1.0-preview.jar');
  run('unzip',['-tq',standalone],{state});
  const file=path.join(root,'target/ai-fabric-runtime-0.1.0-preview.jar');
  run('unzip',['-tq',file],{state});
  const disk=statfsSync(state);fail(disk.bavail*disk.bsize>4*1024**3,'At least 4 GiB host headroom is required for the local runtime overlay');
  const stage=mkdtempSync(path.join(state,'runtime-build-'));
  try {
    copyFileSync(standalone,path.join(stage,'connector.jar'));
    copyFileSync(path.join(connector,'docker-entrypoint.sh'),path.join(stage,'connector-entrypoint.sh'));
    copyFileSync(file,path.join(stage,'runtime.jar'));copyFileSync(path.join(root,'docker-entrypoint.sh'),path.join(stage,'runtime-entrypoint.sh'));
    copyFileSync(path.join(root,'deployment-entrypoint.sh'),path.join(stage,'entrypoint.sh'));copyFileSync(path.join(directory,'Dockerfile.runtime-local'),path.join(stage,'Dockerfile'));
    const output=run('docker',['--context','desktop-linux','build','--pull=false','-t','loomai-self-hosted-runtime:local',stage],{state});
    privateWrite(state,'runtime-build.private.log',output);
    const image=JSON.parse(run('docker',['--context','desktop-linux','image','inspect','loomai-self-hosted-runtime:local'],{state}))[0];
    privateWrite(state,'runtime-artifact.private.json',json({builtAt:new Date().toISOString(),imageId:image.Id,jarSha256:createHash('sha256').update(readFileSync(file)).digest('hex'),
      connectorSha256:createHash('sha256').update(readFileSync(standalone)).digest('hex'),
      sourceState:'local-working-tree-not-a-published-release',base:'cached-OCR-evaluation-runtime',registryManifest:'NOT_YET_PUSHED'}));
    console.log('Built current local runtime overlay: '+image.Id);
  } finally {rmSync(stage,{recursive:true,force:true});}
  process.exit(0);
}
const jar=path.join(repository,'Platfrom/backend/target/ai-enablement-platform-backend-release.jar');
const assets=path.join(repository,'Platfrom/backend/target/customer-hosted-assets');
const disk=statfsSync(state);fail(disk.bavail*disk.bsize>2*1024**3,'At least 2 GiB host headroom is required; build not started');
run('unzip',['-tq',jar],{state});
const contents=run('unzip',['-Z1',jar],{state}).split('\n');
for(const file of ['selfhosted/SelfHostedIdentityService.class','selfhosted/SelfHostedCoolifyRegistration.class','application-self-hosted.yml'])
  fail(contents.some(p=>p.endsWith('/'+file)),`Current JAR lacks ${file}; do not use an old cached backend`);
const catalog=JSON.parse(readFileSync(path.join(assets,'catalog.json'),'utf8'));
const entries=[catalog.installer,catalog.workspace,...catalog.experiencePacks];
const stage=mkdtempSync(path.join(state,'backend-build-'));
try {
  const target=path.join(stage,'Platfrom/backend/target');mkdirSync(target,{recursive:true,mode:0o700});
  copyFileSync(jar,path.join(target,path.basename(jar)));copyFileSync(path.join(directory,'Dockerfile.backend'),path.join(stage,'Dockerfile'));
  for(const entry of entries) {
    fail(entry && typeof entry.file==='string' && !path.isAbsolute(entry.file),'Invalid asset catalog entry');
    const file=path.resolve(assets,entry.file);
    fail(file.startsWith(assets+path.sep) && lstatSync(file).isFile() && !lstatSync(file).isSymbolicLink(),'Asset escapes the reviewed build directory');
    const bytes=readFileSync(file),digest=createHash('sha256').update(bytes).digest('hex');
    fail(digest===entry.sha256 && bytes.length===entry.size,'Built workspace asset checksum mismatch');
    const destination=path.join(target,'customer-hosted-assets',entry.file);mkdirSync(path.dirname(destination),{recursive:true});copyFileSync(file,destination);
  }
  copyFileSync(path.join(assets,'catalog.json'),path.join(target,'customer-hosted-assets/catalog.json'));
  const output=run('docker',['--context','desktop-linux','build','--pull=false','-t','loomai-self-hosted-backend:local',stage],{state});
  privateWrite(state,'backend-build.private.log',output);
  const image=JSON.parse(run('docker',['--context','desktop-linux','image','inspect','loomai-self-hosted-backend:local'],{state}))[0];
  privateWrite(state,'backend-artifact.private.json',json({builtAt:new Date().toISOString(),imageId:image.Id,jarSha256:createHash('sha256').update(readFileSync(jar)).digest('hex'),
    assetCatalogSha256:createHash('sha256').update(readFileSync(path.join(assets,'catalog.json'))).digest('hex'),sourceState:'local-working-tree-not-a-published-release'}));
  console.log('Built current lean backend from explicit JAR and checksum-verified assets: '+image.Id);
} finally {rmSync(stage,{recursive:true,force:true});}
