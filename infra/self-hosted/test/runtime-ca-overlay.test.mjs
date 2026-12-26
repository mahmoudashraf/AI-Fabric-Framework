import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {assertOverlay,baseReference,overlayRepository,registryManifest} from '../lab/runtime-ca-overlay.mjs';

const ca='a'.repeat(64),config={Entrypoint:['/app/entrypoint.sh'],Cmd:null,User:'',Env:['JAVA_OPTS=']};
const base={Config:config,RootFS:{Layers:['original-layer']}};
const overlay=()=>({Config:{...config,Labels:{'loomai.installation-ca-sha256':ca}},RootFS:{Layers:['original-layer','ca-copy','trust-import']}});
const observed={files:{'/app/runtime.jar':'actual-runtime-sha','/app/entrypoint.sh':'actual-entrypoint-sha'},
  capabilityManifest:{schemaVersion:'loomai-runtime-capabilities-v1',frameworkVersion:'0.8.74'}};

test('base is the exact existing inner-registry manifest, not an image config ID',()=>{
  assert.equal(baseReference,'localhost:15000/runtime@sha256:d02b5b9d50f2edae20f82ee7afaea2dc8832fcddf75894e31c7276bc70cc8097');
  assert.equal(overlayRepository,'localhost:15000/runtime');
});
test('accepts only unchanged launch, files, capabilities, base layers and matching public CA provenance',()=>{
  assertOverlay(base,overlay(),observed,structuredClone(observed),ca);
  for(const patch of [{files:{}},{capabilityManifest:{schemaVersion:'different'}}])
    assert.throws(()=>assertOverlay(base,overlay(),observed,{...observed,...patch},ca));
  for(const change of [image=>image.Config.Entrypoint=['other'],image=>image.Config.Env=['TLS_DISABLED=true'],
    image=>image.RootFS.Layers=['different-base','ca-copy'],image=>image.Config.Labels['loomai.installation-ca-sha256']='other']) {
    const image=overlay();change(image);assert.throws(()=>assertOverlay(base,image,observed,observed,ca));
  }
});
test('manifest provenance comes from one actual registry digest header',()=>{
  const digest='sha256:'+'b'.repeat(64);
  assert.equal(registryManifest('HTTP/1.1 200 OK\r\nDocker-Content-Digest: '+digest+'\r\n'),digest);
  for(const headers of ['', 'Docker-Content-Digest: config-id', 'Docker-Content-Digest: '+digest+'\nDocker-Content-Digest: '+digest])assert.throws(()=>registryManifest(headers));
});
test('recipe adds only the public CA and keeps both system and Java default roots',()=>{
  const recipe=readFileSync(new URL('../lab/Dockerfile.runtime-ca-overlay',import.meta.url),'utf8');
  assert(recipe.includes('FROM ${RUNTIME_BASE}'));assert(recipe.includes('update-ca-certificates'));
  assert(recipe.includes('-cacerts -storepass changeit'));assert(recipe.includes('COPY public-ca.crt '));
  for(const forbidden of ['ENTRYPOINT','CMD ','COPY .','ca-key','leaf-key','apt-get','--insecure','trustAll'])assert(!recipe.includes(forbidden));
});
