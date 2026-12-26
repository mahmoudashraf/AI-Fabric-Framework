import {readFileSync} from 'node:fs';
import path from 'node:path';
import {fail,json,privateWrite,release} from '../lib.mjs';
import {transfer} from './transfer.mjs';

export async function registry({state,docker,serverId,image,repository='runtime',tag='local'}) {
  fail(/^[a-z][a-z0-9-]{0,63}$/.test(repository) && /^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,63}$/.test(tag),'Invalid local registry repository or tag');
  const exec=(...args)=>docker('exec',serverId,...args);
  const owner=JSON.parse(readFileSync(path.join(state,'outer-identity.json'),'utf8')).installationId;
  const source=JSON.parse(docker('image','inspect',image))[0];
  try{docker('image','inspect',release.labRegistryImage);}catch{docker('pull',release.labRegistryImage);}
  const registryImage=JSON.parse(docker('image','inspect',release.labRegistryImage))[0];
  await transfer({state,docker,serverId,images:[source.Id,registryImage.Id]});
  const name='loomai-self-hosted-registry',volume='loomai-self-hosted-registry-data';
  const label='loomai.lab-owner';
  let existing;
  try{existing=JSON.parse(exec('docker','inspect',name))[0];}catch{}
  if(existing) {
    fail(existing.Config.Labels?.[label]===owner && existing.Image===registryImage.Id,'Existing local registry is not owned by this lab');
    const bindings=existing.HostConfig.PortBindings?.['5000/tcp'];fail(bindings?.length===1 && bindings[0].HostIp==='127.0.0.1' && bindings[0].HostPort==='15000','Registry is not inner-loopback only');
    if(!existing.State.Running)exec('docker','start',name);
  } else {
    const volumes=exec('docker','volume','ls','-q','--filter','name=^'+volume+'$').split('\n').filter(Boolean);
    if(volumes.length)fail(JSON.parse(exec('docker','volume','inspect',volume))[0].Labels?.[label]===owner,'Existing registry data volume is not owned by this lab');
    else exec('docker','volume','create','--label',label+'='+owner,volume);
    exec('docker','run','-d','--name',name,'--label',label+'='+owner,'--restart','unless-stopped','--memory','128m','--cpus','0.5',
      '--publish','127.0.0.1:15000:5000','--mount','type=volume,source='+volume+',target=/var/lib/registry',registryImage.Id);
  }
  exec('curl','--fail','--silent','--show-error','--retry','10','--retry-delay','1','--retry-all-errors','http://127.0.0.1:15000/v2/');
  const ref='localhost:15000/'+repository+':'+tag;
  exec('docker','image','tag',source.Id,ref);exec('docker','image','push',ref);
  const pushed=JSON.parse(exec('docker','image','inspect',ref))[0];
  const digest=pushed.RepoDigests.find(value=>value.startsWith('localhost:15000/'+repository+'@sha256:'));
  fail(digest,'Registry did not return a native repository manifest digest');
  exec('docker','image','pull',digest);
  const pulled=JSON.parse(exec('docker','image','inspect',digest))[0];fail(pulled.Id===source.Id,'Local registry pulled a different config image');
  const record={observedAt:new Date().toISOString(),kind:'isolated-lab-registry',sourceImageId:source.Id,registryManifestReference:digest,
    manifestReference:digest,imageRepository:'localhost:15000/'+repository,imageDigest:digest.slice(digest.indexOf('@')+1),imageTag:tag,
    digestKind:'registry-repository-manifest',innerLoopbackOnly:true,publicRegistryChanged:false,brainDeploymentTested:false};
  if(repository==='runtime') {
    const code="import json,zipfile;z=zipfile.ZipFile('/app/runtime.jar');n=[n for n in z.namelist() if n.endswith('META-INF/loomai/runtime-capabilities.json')];assert len(n)==1;print(z.read(n[0]).decode())";
    const manifest=JSON.parse(exec('docker','run','--rm','--network','none','--memory','128m','--entrypoint','/usr/local/bin/python',source.Id,'-I','-B','-c',code));
    fail(manifest.schemaVersion==='loomai-runtime-capabilities-v1','The actual image does not contain the required runtime capability contract');
    Object.assign(record,{serviceName:'ai-fabric-runtime',artifactRole:'RUNTIME',capabilityManifest:manifest});
    privateWrite(state,'runtime-capabilities.private.json',json(manifest));
  }
  privateWrite(state,'registry-artifact.private.json',json(record));
  console.log(json({manifestReference:record.manifestReference,sourceImageId:record.sourceImageId,capabilityManifestPresent:!!record.capabilityManifest,innerLoopbackOnly:true}).trim());return record;
}
