import test from 'node:test';
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {chmodSync,existsSync,mkdtempSync,readFileSync,rmSync,writeFileSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {rootCertificates} from 'node:tls';
import {composeRunner,normalizeConfig,prepare,readEnv,readInstallation,run} from '../lib.mjs';
import {attach} from '../attach.mjs';
import {argumentsFor} from '../loomai.mjs';

const image='sha256:'+'a'.repeat(64);
function fixture(t) {
  const root=mkdtempSync(path.join(os.tmpdir(),'loomai-pg-test-'));
  t.after(()=>rmSync(root,{recursive:true,force:true}));
  const db={mode:'external-postgres',operation:'initialize-empty',host:'customer-db.example.org',
    database:'loomai',port:5432,appRole:'platform_app',migrationRole:'ddl_owner',
    passwordFile:path.join(root,'app'),migrationPasswordFile:path.join(root,'ddl'),
    tls:{mode:'verify-full',caFile:path.join(root,'ca.pem')}};
  writeFileSync(db.tls.caFile,rootCertificates[0]);
  writeFileSync(db.passwordFile,'placeholder-$-app-only',{mode:0o600});
  writeFileSync(db.migrationPasswordFile,'placeholder-migration-only',{mode:0o600});
  return {state:path.join(root,'state'),db,config:{schemaVersion:2,mode:'lab',project:'loomai-pg-test',
    adminEmail:'admin@example.org',ownerEmail:'owner@example.org',workspaceName:'Test',publicDomainSuffix:'localhost',
    consoleUrl:'http://localhost:19881',apiUrl:'http://localhost:19888',images:{worker:image,backend:image,console:image},
    platformDatabase:db}};
}

test('external database descriptor cannot inject JDBC, weaken TLS or repurpose credentials',t=>{
  const {db,config}=fixture(t);
  for (const patch of [{port:0},{host:'valid?sslmode=disable'},{database:'name/options'},
    {appRole:'postgres'},{migrationRole:db.appRole},{tls:{...db.tls,mode:'require'}},
    {password:'raw'},{passwordFile:'relative'},{host:'127.0.0.1'},{operation:'restore'}]) {
    assert.throws(()=>normalizeConfig({...config,platformDatabase:{...db,...patch}}));
  }
  assert.throws(()=>normalizeConfig({...config,schemaVersion:1}));
  assert.throws(()=>normalizeConfig({...config,mode:'server',platformDatabase:undefined}),/explicitly select/);
  assert.throws(()=>argumentsFor(['attach']),/descriptor/);
});

test('private external state has no migration credential, no local DB and is idempotent',t=>{
  const {state,config,db}=fixture(t);
  const first=prepare(config,state);
  assert(!existsSync(path.join(state,'platform-database.env')));
  assert.equal(readFileSync(path.join(state,'platform-password'),'utf8'),'placeholder-$-app-only');
  const env=readEnv(path.join(state,'backend.env'));
  assert.equal(env.PLATFORM_DB_PASSWORD,undefined);
  assert.match(env.PLATFORM_DB_URL,/sslmode=verify-full&sslrootcert=/);
  assert(!JSON.stringify(env).includes('placeholder'));
  rmSync(db.migrationPasswordFile);
  assert.equal(prepare(config,state).installationId,first.installationId);
  assert.throws(()=>prepare({...config,platformDatabase:{mode:'local-postgres'}},state));
  chmodSync(path.join(state,'platform-password'),0o644);
  assert.throws(()=>readInstallation(state),/private regular/);
});

test('attach refuses new state, other installation, running API or missing fencing',t=>{
  const {state,db,config}=fixture(t);
  const identity=prepare(config,state);
  const existing={...db,operation:'attach-existing'};
  delete existing.migrationRole;
  delete existing.migrationPasswordFile;
  assert.throws(()=>prepare({...config,platformDatabase:existing},state+'-new'),/attach/);
  const rt={state,config,identity,initialized:true,compose:()=> 'running'};
  const descriptor={installationId:identity.installationId,sourceFenced:true,platformDatabase:existing};
  assert.throws(()=>attach(rt,{...descriptor,sourceFenced:false}),/fence/);
  assert.throws(()=>attach(rt,{...descriptor,installationId:'other'}),/matching/);
  assert.throws(()=>attach(rt,descriptor),/Stop the API/);
});

for(const mode of ['legacy','local-postgres','external-postgres']) {
  test('render actual Docker Compose configuration: '+mode,t=>{
    try {execFileSync('docker',['compose','version'],{stdio:'ignore'});}
    catch {return t.skip('Docker Compose is not installed');}
    const {state,config}=fixture(t);
    if(mode==='legacy'){delete config.platformDatabase;config.schemaVersion=1;}
    if(mode==='local-postgres')config.platformDatabase={mode};
    const prepared=prepare(config,state);
    const compose=composeRunner((...args)=>run('docker',args),prepared.state,prepared.config);
    const model=JSON.parse(compose('config','--format','json'));
    assert(model.services['coolify-postgres']);
    const local=mode!=='external-postgres';
    assert.equal(!!model.services['platform-postgres'],local);
    assert.equal(!!model.volumes['platform-db'],local);
    assert.equal(!!model.services.api.depends_on?.['platform-postgres'],local);
    if(!local) {
      assert(!JSON.stringify(model).includes('placeholder-'));
      assert.equal(model.services.api.environment.SPRING_FLYWAY_ENABLED,'false');
      assert(model.services.api.volumes.some(v=>v.read_only && v.target.endsWith('spring.datasource.password')));
      assert(!model.services.console.environment.PLATFORM_DB_URL);
    }
  });
}
