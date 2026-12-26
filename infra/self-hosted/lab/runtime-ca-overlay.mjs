import {createHash,randomUUID,X509Certificate} from 'node:crypto';
import {readFileSync} from 'node:fs';
import path from 'node:path';
import {fileURLToPath,pathToFileURL} from 'node:url';
import {isDeepStrictEqual} from 'node:util';
import {fail,json,privateWrite} from '../lib.mjs';
import {ownedLab} from './owned.mjs';
import {assertTlsBinding} from './tls-policy.mjs';

export const baseReference='localhost:15000/runtime@sha256:d02b5b9d50f2edae20f82ee7afaea2dc8832fcddf75894e31c7276bc70cc8097';
export const overlayRepository='localhost:15000/runtime';
const inner='/var/lib/loomai-install/state';
const sha256=value=>createHash('sha256').update(value).digest('hex');
const imageFilesCode=String.raw`import hashlib,json,zipfile
files={}
for name in ['runtime.jar','connector.jar','vectorization-runner.jar','entrypoint.sh','runtime-entrypoint.sh','connector-entrypoint.sh','vectorization-runner-entrypoint.sh']:
 h=hashlib.sha256()
 with open('/app/'+name,'rb') as f:
  for block in iter(lambda:f.read(1048576),b''):h.update(block)
 files['/app/'+name]=h.hexdigest()
with zipfile.ZipFile('/app/runtime.jar') as z:
 names=[n for n in z.namelist() if n.endswith('META-INF/loomai/runtime-capabilities.json')]
 assert len(names)==1
 capabilities=json.loads(z.read(names[0]))
print(json.dumps({'files':files,'capabilityManifest':capabilities}))`;

export function assertOverlay(base,image,before,after,caSha256) {
  fail(isDeepStrictEqual(before,after),'CA overlay changed JARs, entrypoints or runtime capabilities');
  fail(after.capabilityManifest?.schemaVersion==='loomai-runtime-capabilities-v1','Actual runtime capability manifest is missing');
  fail(isDeepStrictEqual(base.Config.Entrypoint,image.Config.Entrypoint)
    &&isDeepStrictEqual(base.Config.Cmd,image.Config.Cmd)&&base.Config.User===image.Config.User
    &&isDeepStrictEqual(base.Config.Env,image.Config.Env),'CA overlay changed runtime launch configuration');
  const layers=base.RootFS.Layers;
  fail(isDeepStrictEqual(image.RootFS.Layers.slice(0,layers.length),layers)&&image.RootFS.Layers.length>layers.length,'CA overlay does not retain the exact cached base layers');
  fail(image.Config.Labels?.['loomai.installation-ca-sha256']===caSha256,'Image CA provenance label differs from the public input');
}

export function registryManifest(headers) {
  const values=headers.split(/\r?\n/).filter(line=>/^docker-content-digest:/i.test(line)).map(line=>line.slice(line.indexOf(':')+1).trim());
  fail(values.length===1&&/^sha256:[a-f0-9]{64}$/.test(values[0]),'Local registry did not return one actual manifest digest');
  return values[0];
}

export async function main(argv=process.argv.slice(2)) {
  fail(argv.length===2&&argv[0]==='--state'&&path.isAbsolute(argv[1]),'Use runtime-ca-overlay.mjs --state /absolute/private/lab');
  const lab=ownedLab(argv[1]),exec=lab.exec;
  const identity=JSON.parse(exec('cat',inner+'/installation.json'));
  const tls=JSON.parse(exec('cat',inner+'/lab-tls.private.json'));
  const placement=JSON.parse(exec('node','--input-type=module','-e',
    "import{readFileSync}from'node:fs';const{serverUuid,destinationUuid,publicDomainSuffix}=JSON.parse(readFileSync(process.argv[1],'utf8'));console.log(JSON.stringify({serverUuid,destinationUuid,publicDomainSuffix}));",inner+'/coolify-registration.private.json'));
  assertTlsBinding(tls,identity,placement);
  fail(tls.configured===true&&tls.outerInstallationId===lab.owner.installationId,'Configured CA does not belong to this owned lab');
  const caPem=exec('cat',inner+'/lab-tls/ca.pem')+'\n',ca=new X509Certificate(caPem),caSha256=sha256(ca.raw);
  fail(ca.ca&&ca.verify(ca.publicKey)&&ca.fingerprint256===tls.caFingerprint256,'Public CA differs from this installation TLS authority');
  const base=JSON.parse(exec('docker','image','inspect',baseReference))[0];
  fail(base.RepoDigests?.includes(baseReference)&&['','0','root','0:0'].includes(base.Config.User??''),'Exact cached runtime base is missing or no longer builds as root; no pull is attempted');
  const registry=JSON.parse(exec('docker','inspect','loomai-self-hosted-registry'))[0];
  const bindings=registry.HostConfig.PortBindings?.['5000/tcp'];
  fail(registry.State.Running&&registry.Config.Labels?.['loomai.lab-owner']===lab.owner.installationId
    &&bindings?.length===1&&bindings[0].HostIp==='127.0.0.1'&&bindings[0].HostPort==='15000','Existing owned inner-loopback registry required; none is created or changed');
  const recipe=readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)),'Dockerfile.runtime-ca-overlay'),'utf8');
  const context=inner+'/lab-tls/runtime-ca-overlay',lock=inner+'/.command-lock';
  const stage=String.raw`import{existsSync,lstatSync,mkdirSync,readFileSync,rmdirSync}from'node:fs';import{privateWrite}from'/opt/loomai/lib.mjs';
const[state,context,recipe]=process.argv.slice(1),lock=state+'/.command-lock';mkdirSync(lock,{mode:0o700});
try{if(!existsSync(context))mkdirSync(context,{mode:0o700});const s=lstatSync(context);if(!s.isDirectory()||s.isSymbolicLink()||(s.mode&0o077))throw Error('Private build context required');privateWrite(context,'Dockerfile',recipe);privateWrite(context,'public-ca.crt',readFileSync(state+'/lab-tls/ca.pem'));privateWrite(context,'.dockerignore','*\n!Dockerfile\n!public-ca.crt\n');}catch(e){rmdirSync(lock);throw e;}`;
  exec('node','--input-type=module','-e',stage,inner,context,recipe);
  try {
    const inspectFiles=id=>JSON.parse(exec('docker','run','--rm','--network','none','--read-only','--cap-drop','ALL',
      '--security-opt','no-new-privileges','--user','65534:65534','--memory','128m','--cpus','0.5','--entrypoint','/usr/local/bin/python',id,'-I','-B','-c',imageFilesCode));
    const before=inspectFiles(base.Id),repository=overlayRepository,tag='local-ca-'+caSha256.slice(0,12)+'-'+randomUUID(),reference=repository+':'+tag;
    exec('env','DOCKER_BUILDKIT=0','docker','build','--pull=false','--network','none','--build-arg','RUNTIME_BASE='+baseReference,
      '--build-arg','INSTALLATION_CA_SHA256='+caSha256,'--tag',reference,context);
    const image=JSON.parse(exec('docker','image','inspect',reference))[0],after=inspectFiles(image.Id);
    assertOverlay(base,image,before,after,caSha256);
    exec('docker','image','push',reference);
    const digest=registryManifest(exec('curl','--fail','--silent','--show-error','--head','--noproxy','*',
      '--header','Accept: application/vnd.docker.distribution.manifest.v2+json, application/vnd.oci.image.manifest.v1+json',
      'http://127.0.0.1:15000/v2/runtime/manifests/'+tag));
    const manifestReference=repository+'@'+digest,pushed=JSON.parse(exec('docker','image','inspect',manifestReference))[0];
    fail(pushed.Id===image.Id&&pushed.RepoDigests.includes(manifestReference),'Pushed native manifest does not resolve to the verified overlay image');
    const record={observedAt:new Date().toISOString(),kind:'isolated-lab-private-ca-overlay',
      sourceBaseManifestReference:baseReference,sourceBaseImageId:base.Id,sourceImageId:image.Id,
      registryManifestReference:manifestReference,manifestReference,imageRepository:repository,imageTag:tag,imageDigest:digest,
      digestKind:'registry-repository-manifest',serviceName:'ai-fabric-runtime',artifactRole:'RUNTIME',capabilityManifest:after.capabilityManifest,
      unchangedFileSha256:after.files,caCertificateSha256:caSha256,caFingerprint256:ca.fingerprint256,
      dockerfileSha256:sha256(recipe),privateSigningKeysIncluded:false,oldSourceArtifactChanged:false,brainDeploymentTested:false};
    privateWrite(lab.state,'runtime-ca-overlay.private.json',json(record));
    console.log(json({manifestReference,imageId:image.Id,provenance:path.join(lab.state,'runtime-ca-overlay.private.json'),
      jarsEntrypointsCapabilitiesUnchanged:true,artifactRegistration:'NOT_PERFORMED',apply:'NOT_PERFORMED'}).trim());
  } finally {exec('rmdir',lock);}
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href)main().catch(error=>{console.error(error.message);process.exitCode=1;});
