import assert from 'node:assert/strict';
import {randomBytes} from 'node:crypto';
import {existsSync} from 'node:fs';
import path from 'node:path';
import {parseEnv} from 'node:util';
import {ownedLab} from '../../infra/self-hosted/lab/owned.mjs';
import {Api,digest,loadFixture,privateJson,privateWrite} from './journey-api.mjs';

const [state,phase]=process.argv.slice(2);
assert.ok(['baseline','resumed','upgraded','rollback','recovered'].includes(phase));
const lab=ownedLab(state);
assert.equal(lab.config.project,'loomai-release-proof');
const dir=path.join(state,'release-proof');
const {credentials,bootstrap}=loadFixture(state);
const admin=new Api(lab.config.apiUrl,{receiptDir:dir}),owner=new Api(lab.config.apiUrl,{receiptDir:dir});
const get=async url=>(await owner.request(url)).value;
const inside=file=>lab.exec('cat','/var/lib/loomai-install/state/'+file);
const record=JSON.parse(inside('distribution.private.json'));
const env=parseEnv(inside('backend.env'));
const proof=phase+'.private.json';
const current=record.current.doc.version;
assert.equal(current,['upgraded','recovered'].includes(phase)?'1.1.0':'1.0.0');
function storageSnapshot() {
  // Compute checksums on the isolated database server. No row or credential leaves PostgreSQL.
  return Object.fromEntries(['platform_deployment_drafts','platform_deployment_versions','platform_secrets'].map(table=>[
    table,lab.exec('docker','exec','loomai-release-proof-platform-postgres-1','psql','-XAt','-U','platform','-d','loomai','-c',
      "select count(*), md5(coalesce(string_agg(row_data, '' order by row_data),'')) from (select row_to_json(t)::text row_data from "+table+" t) rows_to_verify")
  ]));
}
function documentFile(id,create=false) {
  assert.match(id,/^dep-[a-f0-9]{8}$/);
  const dir='/srv/loomai/document-sources/'+id+'/dtp-self-hosted-staging';
  const file=dir+'/release-proof.txt';
  if(create)lab.exec('node','-e',
    "const fs=require('fs');fs.mkdirSync(process.argv[1],{recursive:true});if(!fs.existsSync(process.argv[2]))fs.writeFileSync(process.argv[2],require('crypto').randomUUID(),{flag:'wx'})",dir,file);
  return digest(lab.exec('cat',file));
}
async function snapshot(id) {
  const root='/api/deployments/'+id;
  const draft=await get(root+'/draft');
  const secrets=await get(root+'/secrets');
  assert.ok(secrets.secrets.some(s=>s.present&&s.name.endsWith('ROLLBACK_TEST')));
  const binding=await get(root+'/document-storage-bindings');
  assert.equal(binding.filter(b=>b.status==='CONFIGURED').length,2);
  const versions=await get(root+'/versions');
  return {id,file:documentFile(id),draft:digest(draft),configuration:digest(Object.fromEntries(Object.entries(draft).filter(([k])=>k.endsWith('Config')))),
    name:(await get('/api/deployments')).find(b=>b.id===id).name,versions:digest(versions),
    secrets:digest(secrets.secrets.filter(s=>s.present).map(s=>s.name).sort()),bindings:digest(binding)};
}
async function create(name,tokens) {
  const existing=(await get('/api/deployments')).filter(b=>b.name===name);
  assert.ok(existing.length<=1);
  const brain=existing[0]??(await owner.request('/api/self-hosted/brains',{method:'POST',body:{name,templateCode:'ai-customer-experience'}})).value;
  const root='/api/deployments/'+brain.id;
  const draft=await get(root+'/draft');
  if(!(await get(root+'/secrets')).secrets.some(s=>s.present && s.name.endsWith('ROLLBACK_TEST')))
    await owner.request(root+'/secrets',{method:'POST',body:{name:'ROLLBACK_TEST',purpose:'OPENAI_API_KEY',value:'sk-local-test-'+randomBytes(24).toString('hex')}});
  if(draft.providerConfig.openaiMaxTokens!==tokens) {
    await owner.request('/api/deployment-drafts/'+draft.id,{method:'PUT',body:{
      providerConfig:{...draft.providerConfig,llmProvider:'openai',embeddingProvider:'openai',vectorStrategy:'lucene',openaiMaxTokens:tokens}}});
  }
  assert.equal((await get(root+'/draft')).providerConfig.openaiMaxTokens,tokens);
  documentFile(brain.id,true);
  if(phase==='upgraded' && !(await get(root+'/versions')).length) {
    const base='/api/deployment-drafts/'+draft.id;
    const validation=(await owner.request(base+'/validate',{method:'POST'})).value;
    if(validation.publishReady) {
      await owner.request(base+'/publish',{method:'POST'});
      assert.ok((await get(root+'/versions')).length);
    }
  }
  return snapshot(brain.id);
}
try {
  await owner.login(credentials.ownerEmail,credentials.ownerPassword,'CUSTOMER_ADMIN');
  await admin.login(credentials.email,credentials.password,'PLATFORM_ADMIN');
  if(phase==='upgraded') {
    const report=(await admin.request('/api/self-hosted/updates')).value;
    assert.equal(report.current,current);
    assert.equal(report.previous,'1.0.0');
    assert.equal(report.operation,'ready');
    await owner.request('/api/self-hosted/updates',{expected:403});
  }
  const shared={installation:env.PLATFORM_INSTALLATION_ID,workspace:bootstrap.customerId,owner:bootstrap.ownerUserId,
    credentials:digest(Object.entries(env).filter(([k])=>/KEY|TOKEN|PASSWORD|SECRET/.test(k))),
    cluster:digest(inside('coolify-registration.private.json')),schema:record.schema,
    databases:lab.exec('docker','ps','--filter','label=loomai.installation='+record.installationId,'--format','{{.Names}} {{.ID}}')
      .split('\n').filter(row=>row.includes('postgres')||row.includes('coolify')).sort()};
  assert.equal(shared.installation,record.installationId);
  assert.ok(shared.databases.length>=4);
  const brains=[];
  if(phase==='baseline')brains.push(await create('Release proof alpha',1357));
  else {
    const prior=privateJson(path.join(dir,(['upgraded','resumed'].includes(phase)?'baseline':'upgraded')+'.private.json'));
    assert.deepEqual(shared,prior.shared);
    assert.deepEqual(storageSnapshot(),prior.rows);
    for(const expected of prior.brains) {
      const actual=await snapshot(expected.id);assert.deepEqual(actual,expected);brains.push(actual);
    }
    if(phase==='upgraded')brains.push(await create('Release proof beta',2468));
  }
  if(existsSync(path.join(dir,proof)))assert.deepEqual(brains,privateJson(path.join(dir,proof)).brains);
  privateWrite(dir,proof,{phase,current,shared,brains,rows:storageSnapshot()});
  console.log(JSON.stringify({phase,current,brains:brains.length,withVersions:brains.filter(b=>b.versions!==digest([])).length,ownerAndAdminLogin:true,storageBindings:brains.length*2,
    databaseAndControllerContainers:shared.databases.length,adminOnlyReportTested:phase==='upgraded'}));
} finally {await owner.logout();await admin.logout();}
