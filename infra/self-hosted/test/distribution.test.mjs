import {test} from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync} from 'node:crypto';
import {appendFileSync,mkdtempSync,readFileSync,rmSync,statSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {composeRunner,release} from '../lib.mjs';
import {authenticate,candidate,compatible,components,hash,pull,readPackage,validateRelease} from '../distribution.mjs';
import {changedServices,preparePackage,report} from '../maintenance.mjs';
import {signPackage} from '../publish.mjs';
import {argumentsFor} from '../loomai.mjs';

function fixture(t) {
  const dir=mkdtempSync(path.join(os.tmpdir(),'release-proof-'));
  t.after(()=>rmSync(dir,{recursive:true,force:true}));
  const key=generateKeyPairSync('ed25519').privateKey;
  const doc={format:'loomai-distribution-v1',version:'1.0.0',contract:'same-schema-v1',upgradeFrom:[],
    capabilities:{aiFabricVersion:release.aiFabricFrameworkVersion,schemaVersion:'loomai-runtime-capabilities-v1',
      supportedBehaviorTypes:['CONVERSATIONAL'],capabilities:['ai-fabric-core','ai-fabric-chat-session']},
    images:Object.fromEntries(components.map(k=>[k,'localhost:15000/'+k+'@sha256:'+hash(k)])),
    dependencies:release.images,commit:'e'.repeat(40),build:'local-test',runtimeTag:'1.0.0',migrations:hash('schema')};
  signPackage(doc,key,dir);
  const initial=readPackage(doc.version,dir);
  const update={...doc,version:'1.1.0',upgradeFrom:['1.0.0'],images:{...doc.images,backend:'localhost:15000/backend@sha256:'+hash('new')}};
  signPackage(update,key,dir);
  const next=readPackage(update.version,dir);
  return {dir,key,doc,initial,next};
}
test('approved update and exact version selection use the pinned signing key',t=>{
  const {dir,initial,next}=fixture(t);
  assert.deepEqual(candidate(initial,null,dir),next);
  assert.deepEqual(candidate(initial,'1.1.0',dir),next);
  assert.equal(candidate(next,null,dir),null);
  assert.throws(()=>candidate(next,'1.0.0',dir),/reversible/);
  assert.throws(()=>readPackage('../other',dir),/version/);
  assert.deepEqual(authenticate(initial,dir),initial.doc);
  assert.deepEqual(changedServices(initial.doc,next.doc,[]),['api']);
});
test('rejects modified manifests, saved record modification and reused versions',t=>{
  const {dir,key,doc,initial}=fixture(t);
  assert.throws(()=>signPackage(doc,key,dir));
  appendFileSync(path.join(dir,'1.0.0.json'),' ');
  assert.throws(()=>readPackage('1.0.0',dir),/signature/);
  initial.doc.build='tampered';
  assert.throws(()=>authenticate(initial,dir),/modified/);
});
test('rejects mutable images, wrong architecture, foreign signing keys and incompatible schema',t=>{
  const {doc,initial,next}=fixture(t);
  for(const image of ['latest','sha256:'+hash('image'),'ghcr.io/app:latest']) {
    assert.throws(()=>validateRelease({...doc,images:{...doc.images,backend:image}}),/immutable/);
  }
  assert.throws(()=>compatible(initial,{...next,signer:'someone-else'}),/signing/);
  assert.throws(()=>compatible(initial,{...next,doc:{...next.doc,migrations:hash('other')}}),/reversible/);
  assert.throws(()=>validateRelease({...doc,dependencies:{...doc.dependencies,postgres:'other'}}),/contract/);
  assert.throws(()=>pull({config:{profiles:[]},docker:()=>JSON.stringify([{Os:'linux',Architecture:'arm64'}])},doc),/platform/);
});
test('opted-in installs, upgrades and rollbacks must use a capable signed image before pulling',t=>{
  const {doc}=fixture(t);
  const rt={config:{allowEmbeddedConnector:true,profiles:[]},docker:()=>assert.fail('unexpected pull')};
  for(const cached of [false,true])assert.throws(()=>pull(rt,doc,{cached}),/embedded connector/);
});
test('only active profiles are pulled and rollback can reuse verified cached digests',t=>{
  const {doc}=fixture(t);
  const pulls=[];
  const rt={config:{profiles:[]},docker:(cmd,...args)=>{
    if(cmd==='pull'){pulls.push(args.at(-1));return;}
    return JSON.stringify([{Os:'linux',Architecture:'amd64',RepoDigests:[args.at(-1).replace(/:[^/:@]+@/,'@')]}]);
  }};
  pull(rt,doc);
  assert.equal(pulls.length,7);
  assert.ok(!pulls.includes(doc.images.engage));
  pull(rt,doc,{cached:true});
  assert.equal(pulls.length,7);
});
test('first install mounts the read-only report before startup and keeps it when adding the proxy',t=>{
  const {dir,initial}=fixture(t);
  const rt={state:dir,identity:{installationId:'own'},config:{project:'company',mode:'server',profiles:[]}};
  const compose=composeRunner((...args)=>args,dir,rt.config);
  const overlays=()=>compose('up').filter(arg=>arg.endsWith('.compose.json'));
  assert.deepEqual(overlays(),[]);
  preparePackage(rt,initial);
  const file=path.join(dir,'release.compose.json');
  assert.deepEqual(overlays(),[file]);
  assert.deepEqual(JSON.parse(readFileSync(file,'utf8')).services.api.volumes,[
    {type:'bind',source:path.join(dir,'update-report'),target:'/run/loomai-release',read_only:true}
  ]);
  const proxy=path.join(dir,'proxy.compose.json');
  appendFileSync(proxy,'{}');
  assert.deepEqual(overlays(),[file,proxy]);
});
test('the admin report does not expose keys, registry paths, inactive profiles or raw manifests',t=>{
  const {dir,initial,next}=fixture(t);
  const rt={state:dir,identity:{installationId:'own'},config:{profiles:[]}};
  const status=report(rt,{current:initial},'ready',next);
  assert.equal(status.current,'1.0.0');
  assert.equal(status.candidate,'1.1.0');
  const file=path.join(dir,'update-report/status.json');
  assert.doesNotMatch(readFileSync(file,'utf8'),/localhost|payload|signature|trusted|engage/);
  assert.equal(statSync(file).mode&0o777,0o644);
});
test('upgrade is always explicit, with rollback to the recorded release only',()=>{
  for(const argv of [['upgrade'],['upgrade','--version','latest'],['rollback','--version','1.0.0'],['test-restore'],['install','--version','1.0.0','--infrastructure-only']])
    assert.throws(()=>argumentsFor(argv));
  assert.equal(argumentsFor(['upgrade','--version','1.1.0']).options['--version'],'1.1.0');
})
