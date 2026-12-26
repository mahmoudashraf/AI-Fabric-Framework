import {createHash, createPublicKey, verify} from 'node:crypto';
import {lstatSync,readFileSync,readdirSync} from 'node:fs';
import path from 'node:path';
import {isDeepStrictEqual} from 'node:util';
import {fail,immutableImage,release} from './lib.mjs';
import {external} from './database.mjs';

export const versionPattern=/^(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})$/;
export const components=['installer','backend','console','engage','runtime'];
export const hash=value=>createHash('sha256').update(value).digest('hex');
export const releasesDir='/run/loomai-releases';
export const compare=(a,b)=>{
  const left=a.split('.').map(Number),right=b.split('.').map(Number);
  return left[0]-right[0] || left[1]-right[1] || left[2]-right[2];
};
export function validateConnector(config,doc) {
  if(config.allowEmbeddedConnector===true) {
    fail(doc.capabilities.capabilities.includes('embedded-connector-v1'),
      'The selected installation requires a signed runtime with the embedded connector.');
  }
}
export function validateRelease(doc) {
  fail(doc?.format==='loomai-distribution-v1' && versionPattern.test(doc.version)
    && typeof doc.version==='string','Unsupported distribution or version');
  fail(Array.isArray(doc.upgradeFrom) && doc.upgradeFrom.every(v=>typeof v==='string' && versionPattern.test(v)
    && compare(v,doc.version)<0),'Invalid approved upgrade paths');
  fail(doc.contract==='same-schema-v1' && /^[a-f0-9]{64}$/.test(doc.migrations)
    && isDeepStrictEqual(doc.dependencies,release.images),'Incompatible database or infrastructure contract');
  fail(isDeepStrictEqual(Object.keys(doc.images).sort(),[...components].sort()),'Incomplete release component list');
  for(const key of components) {
    const ref=doc.images[key];
    fail(immutableImage(ref) && /^(?:[a-z0-9.-]+(?::[0-9]+)?\/)(?:[a-z0-9._-]+\/)*[a-z0-9._-]+@sha256:[a-f0-9]{64}$/.test(ref),
      'Expected explicit registry and immutable manifest digest: '+key);
  }
  const capabilities=doc.capabilities;
  fail(capabilities?.schemaVersion==='loomai-runtime-capabilities-v1' && capabilities.aiFabricVersion===release.aiFabricFrameworkVersion
    && capabilities.supportedBehaviorTypes?.includes('CONVERSATIONAL') && capabilities.capabilities?.includes('ai-fabric-core')
    && capabilities.capabilities.includes('ai-fabric-chat-session'),'Incompatible runtime capability manifest');
  fail(/^[a-f0-9]{40}$/.test(doc.commit) && /^[a-zA-Z0-9._-]{1,120}$/.test(doc.build)
    && /^[a-zA-Z0-9._-]{1,100}$/.test(doc.runtimeTag),'Release provenance missing');
  return doc;
}
export function decodeRelease(bytes,signature,key,version) {
  const pub=createPublicKey(key);
  fail(pub.asymmetricKeyType==='ed25519' && verify(null,bytes,pub,signature),'Untrusted release signature');
  const doc=validateRelease(JSON.parse(bytes));
  fail(doc.version===version,'Signed version does not match the requested release');
  return doc;
}
export function readPackage(version,dir=releasesDir) {
  fail(versionPattern.test(version),'Use an exact release version');
  const read=(file,max)=>{
    const p=path.join(dir,file),s=lstatSync(p);
    fail(s.isFile() && s.size>0 && s.size<=max,'Invalid release file: '+file);
    return readFileSync(p);
  };
  const bytes=read(version+'.json',1024*1024);
  const signature=read(version+'.sig',128);
  const key=read('trusted.pem',4096);
  const doc=decodeRelease(bytes,signature,key,version);
  return {doc,signature:signature.toString('base64'),payload:bytes.toString('base64'),signer:hash(key)};
}
export function authenticate(record,dir=releasesDir) {
  const key=readFileSync(path.join(dir,'trusted.pem'));
  fail(record.signer===hash(key),'Installation signing key mismatch');
  const doc=decodeRelease(Buffer.from(record.payload,'base64'),Buffer.from(record.signature,'base64'),key,record.doc.version);
  fail(isDeepStrictEqual(doc,record.doc),'Saved release has been modified');
  return doc;
}
export function compatible(current,next) {
  fail(current.signer===next.signer,'Release signing key changed');
  fail(next.doc.upgradeFrom.includes(current.doc.version) && current.doc.migrations===next.doc.migrations,
    'No approved reversible migration path from this release');
  fail(current.doc.images.installer===next.doc.images.installer,'A different maintenance engine requires a separately verified upgrade');
}
export function candidate(current,version,dir=releasesDir) {
  const wanted=version??readdirSync(dir).filter(file=>file.endsWith('.json')).map(f=>f.slice(0,-5))
    .filter(v=>versionPattern.test(v)&&compare(v,current.doc.version)>0).sort(compare).at(-1);
  if(!wanted)return null;
  const target=readPackage(wanted,dir);
  compatible(current,target);
  return target;
}
export function appImages(doc,profiles) {
  return Object.fromEntries(['backend','console',...(profiles.includes('engage')?['engage']:[])].map(key=>[key,doc.images[key]]));
}
export function pull(rt,doc,{cached=false,all=true}={}) {
  validateConnector(rt.config,doc);
  const refs=[...Object.values(appImages(doc,rt.config.profiles)),doc.images.runtime];
  if(all && external(rt.config))refs.push(release.postgresClient);
  // The worker still uses the local PostgreSQL image for Brain state.
  if(all)for(const k of ['coolify','postgres','coolifyPostgres','redis',...rt.config.profiles.filter(p=>p!=='engage')])
    refs.push(doc.dependencies[k]);
  for(const ref of refs) {
    const canonical=ref.split('@')[0].replace(/:[^/]+$/,'')+'@'+ref.split('@')[1];
    const inspect=()=>JSON.parse(rt.docker('image','inspect',ref))[0];
    let image;
    if(cached)try{image=inspect();}catch{}
    if(!image) {
      rt.docker('pull','--quiet',ref);
      image=inspect();
    }
    fail(image.Os==='linux' && image.Architecture==='amd64' && image.RepoDigests?.includes(canonical),
      'Pulled image platform or repository digest mismatch: '+canonical);
  }
}
export function checkLauncher(pkg) {
  fail(process.env.LOOMAI_TRUSTED_INSTALLER===pkg.doc.images.installer,'Use the separately trusted installer digest for this release');
}
export function inventory(doc,profiles) {
  return Object.fromEntries(components.filter(key=>key!=='engage'||profiles.includes(key))
    .map(key=>[key,doc.images[key].split('@')[1]]));
}
