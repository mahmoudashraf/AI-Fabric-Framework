import {execFileSync as runBytes} from 'node:child_process';
import {createPrivateKey,createPublicKey,sign} from 'node:crypto';
import {existsSync,lstatSync,mkdirSync,mkdtempSync,readFileSync,rmSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {components,hash,validateRelease,versionPattern} from './distribution.mjs';
import {fail,json,privateWrite,release,run} from './lib.mjs';

export function pairedEngine(runtime,connector) {
  const engine=file=>{
    const entries=run('unzip',['-Z1',file]).split('\n').filter(name=>/^BOOT-INF\/lib\/ai-fabric-connector-engine-[^/]+\.jar$/.test(name));
    fail(entries.length===1,'Expected a single packaged connector engine');
    return hash(runBytes('unzip',['-p',file,entries[0]],{maxBuffer:32*1024**2}));
  };
  fail(engine(runtime)===engine(connector),'Runtime and standalone connector contain different engines');
}

function inspectJar(docker,image,backend) {
  const dir=mkdtempSync(path.join(os.tmpdir(),'loomai-inventory-'));
  const jar=path.join(dir,'image.jar');
  const id=docker('create','--network','none',image);
  try {
    docker('cp',id+':/app/'+(backend?'platform-backend':'runtime')+'.jar',jar);
    const entries=run('unzip',['-Z1',jar]).split('\n');
    if(backend) {
      const files=entries.filter(f=>/^BOOT-INF\/classes\/db\/migration\/[^/]+\.sql$/.test(f)).sort();
      fail(files.length>0,'Backend has no migrations');
      // Hash exact paths and bytes, including filenames and SQL whitespace.
      const content=files.map(f=>[f,hash(runBytes('unzip',['-p',jar,f]))]);
      return hash(json(content));
    }
    const files=entries.filter(f=>f.endsWith('META-INF/loomai/runtime-capabilities.json'));
    fail(files.length===1,'Expected a single packaged runtime capability manifest');
    const capabilities=JSON.parse(run('unzip',['-p',jar,files[0]]));
    fail(capabilities.aiFabricVersion===release.aiFabricFrameworkVersion && capabilities.capabilities?.includes('embedded-connector-v1'),
      'Distribution runtime must support both connector placements');
    const connector=path.join(dir,'connector.jar');
    docker('cp',id+':/app/connector.jar',connector);
    pairedEngine(jar,connector);
    return capabilities;
  } finally {
    docker('rm','-v',id);
    rmSync(dir,{recursive:true,force:true});
  }
}
export function signPackage(doc,key,output) {
  validateRelease(doc);
  fail(key.asymmetricKeyType==='ed25519','Release signing key must be Ed25519');
  const trusted=createPublicKey(key).export({type:'spki',format:'pem'});
  if(!existsSync(output))mkdirSync(output,{mode:0o700});
  if(existsSync(path.join(output,'trusted.pem')))
    fail(readFileSync(path.join(output,'trusted.pem'),'utf8')===trusted,'Publisher trust key changed');
  else privateWrite(output,'trusted.pem',trusted,true);
  const bytes=Buffer.from(json(doc));
  privateWrite(output,doc.version+'.sig',sign(null,bytes,key),true);
  privateWrite(output,doc.version+'.json',bytes,true);
}
export async function publish({version,namespace,inputs,upgradeFrom,commit,build,key,output,docker,push,local=false}) {
  fail(versionPattern.test(version) && /^[a-z0-9.-]+(:[0-9]+)?(\/[a-z0-9._-]+)*$/.test(namespace),'Invalid registry namespace or version');
  fail(!existsSync(path.join(output,version+'.json')) && !existsSync(path.join(output,version+'.sig')),'Refusing to overwrite a release');
  const sources={};
  for(const component of components) {
    const image=JSON.parse(docker('image','inspect',inputs[component]))[0];
    fail(image.Os==='linux' && image.Architecture==='amd64','Only linux/amd64 release inputs are supported');
    sources[component]=image.Id;
  }
  const migrations=inspectJar(docker,sources.backend,true);
  const capabilities=inspectJar(docker,sources.runtime,false);
  const images={};
  for(const component of components) {
    const repo=namespace+'/'+component,tag=repo+':'+version;
    const id=sources[component];
    const digest=await push({component,id,tag,repo});
    fail(digest.startsWith(repo+'@sha256:') && !digest.endsWith('@'+id),'Registry manifest digest required');
    images[component]=digest;
    console.log(component+': '+digest);
  }
  const doc={format:'loomai-distribution-v1',version,build,commit,images,capabilities,dependencies:release.images,
    contract:'same-schema-v1',migrations,upgradeFrom,runtimeTag:version,local};
  signPackage(doc,key,output);
  return doc;
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href) {
  const [input,output,keyFile]=process.argv.slice(2);
  fail(input && output && keyFile,'Use publish.mjs INPUT.json RELEASE_DIRECTORY PRIVATE_KEY');
  const stat=lstatSync(keyFile);
  fail(stat.isFile() && !(stat.mode&0o077),'Use a private regular signing key');
  const docker=(...args)=>run('docker',args);
  const options=JSON.parse(readFileSync(input,'utf8'));
  fail(options.namespace?.startsWith('ghcr.io/'),'Explicit GHCR publisher namespace required');
  const key=createPrivateKey(readFileSync(keyFile));
  await publish({...options,output,key,docker,local:false,push:({id,tag,repo})=>{
    docker('tag',id,tag);
    const result=docker('push',tag);
    const digest=result.match(/digest: (sha256:[a-f0-9]{64})/)?.[1];
    fail(digest,'Registry did not return a manifest digest');
    const ref=repo+'@'+digest;
    docker('pull','--quiet',ref);
    fail(JSON.parse(docker('image','inspect',ref))[0].Id===id,'Pushed image failed content verification');
    return ref;
  }});
}
