import test from 'node:test';
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {mkdirSync,mkdtempSync,readFileSync,rmSync} from 'node:fs';
import {userInfo} from 'node:os';
import path from 'node:path';
import {connection,requireControlOnly,runTransfer,targetPrivileges,validateInventory} from '../tools/transfer.mjs';

test('whole-schema export refuses live history, ambiguous results or unprotected credentials',()=>{
  for(const result of ['f','','t\nf'])assert.throws(()=>requireControlOnly('platform',{query:()=>result}),/Separate/);
  requireControlOnly('platform',{query:sql=>{
    assert.match(sql,/public\.thinker_issue_sessions/);
    assert.match(sql,/public\.resolver_executions/);
    assert.match(sql,/public\.platform_authoring_sessions/);
    assert.match(sql,/public\.platform_secrets/);
    return 't';
  }});
  requireControlOnly('operations',{query:()=>assert.fail('No Platform tables in Operations')});
});

const inventory=readFileSync(new URL('../catalog/inventory.sql',import.meta.url),'utf8');
const catalog=JSON.parse(readFileSync(new URL('../catalog/staging.json',import.meta.url),'utf8'));

test('production, credential injection, cross-schema drift and non-TLS remote targets are rejected',()=>{
  const base={service:'platform',environment:'staging',target:{role:'platform_migrate',database:'loomai_staging'}};
  for(const host of ['localhost','example.org','1.2.3.4','db.rds.amazonaws.com?sslmode=disable',
    'loomai-staging-control.sample.eu-central-1.rds.amazonaws.com'])
    assert.throws(()=>connection({...base,target:{...base.target,host}},'target'),/Stockholm/);
  assert.throws(()=>connection({...base,target:{...base.target,
    host:'loomai-staging-control.sample.eu-north-1.rds.amazonaws.com'}},'target'),/password file/);
  assert.throws(()=>connection({...base,environment:'production'},'target'),/staging/);
  assert.throws(()=>connection({...base,target:{role:'app dbname=x',database:'test'}},'target'),/Invalid/);
  for(const item of Object.values(catalog)) {
    assert.throws(()=>validateInventory({...item,tables:[...item.tables,'chat_turns']},item));
    assert.throws(()=>validateInventory({...item,columnSignature:'changed'},item));
    assert.throws(()=>validateInventory({...item,latest:'999'},item));
  }
});

test('real isolated PostgreSQL transfer and refusal when live data or schema drifts',t=>{
  try {execFileSync('initdb',['--version']);} catch {return t.skip('Install PostgreSQL 16-18 client and server binaries');}
  const privateScratch=mkdtempSync('/tmp/loomai-db-');
  const data=path.join(privateScratch,'data');
  const sockets=['source','target'].map(n=>path.join(privateScratch,n));
  sockets.forEach(s=>mkdirSync(s,{mode:0o700}));
  let started=false;
  t.after(()=>{
    if(started)run('pg_ctl','-D',data,'-w','stop');
    rmSync(privateScratch,{recursive:true,force:true});
  });
  const run=(command,...args)=>execFileSync(command,args,{encoding:'utf8',stdio:['ignore','pipe','pipe']});
  run('initdb','-D',data,'--locale=C','--encoding=UTF8','--auth-local=trust','--auth-host=reject','--no-sync');
  run('pg_ctl','-D',data,'-l',path.join(privateScratch,'server.log'),'-o',
    "-c listen_addresses='' -k "+sockets.join(',')+" -c shared_buffers=8MB -c max_connections=10",'-w','start');
  started=true;
  const role=userInfo().username;
  const sql=(d,q)=>run('psql','-h',sockets[0],'-d',d,'-Xq','-v','ON_ERROR_STOP=1','-c',q);
  for(const name of ['source','target'])sql('postgres','CREATE DATABASE '+name);
  sql('source',`CREATE TABLE flyway_schema_history(version text,success boolean,installed_rank int);
    INSERT INTO flyway_schema_history VALUES ('1',true,1);
    CREATE TABLE config(id bigint generated always as identity primary key, draft jsonb);
    INSERT INTO config(draft) VALUES ('{"test":1}');`);
  const config={environment:'staging',service:'platform',lab:true,privateScratch,
    source:{database:'source',role,socket:sockets[0]},target:{database:'target',role,socket:sockets[1]}};
  const sample=JSON.parse(connection(config,'source').query(inventory));
  assert.throws(()=>validateInventory(sample,{...sample,sequences:{}}),/sequence/);
  config.reviewedSignature=runTransfer(config,'inspect',sample).signature;
  assert.throws(()=>runTransfer(config,'copy-frozen',sample),/Review/);
  config.sourceFenced=true;
  config.dataClassificationApproved=true;
  assert(runTransfer(config,'copy-frozen',sample).verified);
  assert(runTransfer(config,'verify',sample).verified);
  assert.throws(()=>runTransfer(config,'copy-frozen',sample),/empty/);
  sql('target',"SELECT nextval('config_id_seq')");
  assert.throws(()=>runTransfer(config,'verify',sample),/differs/);
  sql('target',"SELECT setval('config_id_seq',1,true)");
  assert(runTransfer(config,'verify',sample).verified);
  sql('target','UPDATE config SET draft=NULL');
  assert.throws(()=>runTransfer(config,'verify',sample),/differs/);
  sql('source','CREATE SCHEMA brain; CREATE TABLE brain.chat_turns(id int)');
  assert.throws(()=>runTransfer(config,'inspect',sample),/boundary/);

  // Rehearse both staging owners with a non-superuser administrator, like RDS.
  sql('postgres','CREATE ROLE loomai_dba LOGIN CREATEROLE CREATEDB');
  const roles=new URL('../tools/staging-roles.sql',import.meta.url).pathname;
  const setup=()=>run('psql','-Xq','-h',sockets[0],'-U','loomai_dba','-d','postgres','-f',roles);
  setup();
  assert.throws(setup);
  for(const [service,database,other,login] of [
    ['platform','loomai_staging','operations','staging_service'],
    ['operations','operations','loomai_staging','operations_service']]) {
    const pg=connection({...config,service,target:{database,role:service+'_migrate',socket:sockets[1]}},'target');
    pg.exec('psql',['-Xq','-v','ON_ERROR_STOP=1'],`SET ROLE ${service}_owner;
      CREATE TABLE public.flyway_schema_history (id int);
      CREATE TABLE public.config (id int);`);
    targetPrivileges(service,pg,true);
    targetPrivileges(service,pg);
    const app=(name,query)=>run('psql','-h',sockets[1],'-U',login,'-d',name,'-Xq','-v','ON_ERROR_STOP=1','-c',query);
    app(database,'INSERT INTO public.config VALUES(1);');
    assert.throws(()=>app(database,'CREATE TABLE public.unexpected(id int);'));
    assert.throws(()=>app(database,'DELETE FROM public.flyway_schema_history;'));
    assert.throws(()=>app(other,'SELECT 1;'));
    sql('postgres',`GRANT CONNECT ON DATABASE ${other} TO ${login}`);
    assert.throws(()=>targetPrivileges(service,pg),/cross-service/);
    sql('postgres',`REVOKE CONNECT ON DATABASE ${other} FROM ${login}`);
  }
});
