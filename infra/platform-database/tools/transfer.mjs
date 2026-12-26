#!/usr/bin/env node
// One service per invocation. Archives never contain installation keys or Docker volumes.
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {execFileSync} from 'node:child_process';
import {closeSync,lstatSync,openSync,readFileSync,realpathSync,writeFileSync} from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';

const inventorySql=readFileSync(new URL('../catalog/inventory.sql',import.meta.url),'utf8');
const catalogs=JSON.parse(readFileSync(new URL('../catalog/staging.json',import.meta.url)));
const sha=bytes=>createHash('sha256').update(bytes).digest('hex');
const simple=value=>typeof value==='string' && /^[a-z][a-z0-9_]{0,62}$/.test(value);
const services={
  platform:{database:'loomai_staging',runtime:'staging_service',other:'operations'},
  operations:{database:'operations',runtime:'operations_service',other:'loomai_staging'}
};

export function validateInventory(actual,expected) {
  assert.deepEqual(actual.sequences,expected.sequences,'Unreviewed sequence or ownership');
  assert.deepEqual(actual.tables?.slice().sort(),expected.tables.slice().sort(),'Unreviewed service table set');
  assert.deepEqual(actual.functions.slice().sort(),expected.functions.slice().sort(),'Unreviewed database function');
  assert.equal(actual.triggers,expected.triggers,'Unexpected trigger count');
  assert.equal(actual.latest,expected.latest,'Migration version changed');
  assert.equal(actual.columnSignature,expected.columnSignature,'Database columns changed');
}

function privatePath(file) {
  const stat=lstatSync(file);
  assert(path.isAbsolute(file) && stat.isFile() && !(stat.mode&0o077),'Use absolute private service files');
  return realpathSync(file);
}

export function connection(config,side) {
  const endpoint=config[side];
  assert(['platform','operations'].includes(config.service) && config.environment==='staging',
    'Only the reviewed staging catalog is enabled');
  assert(simple(endpoint.database) && simple(endpoint.role),'Invalid database or role');
  const service=services[config.service];
  if(!config.lab) {
    assert.equal(endpoint.database,service.database,'Wrong service database');
    if(side==='target')assert.equal(endpoint.role,config.service+'_migrate','Use the dedicated migration login');
    else assert(endpoint.socket,'The staging source must be local');
  }
  const env={PATH:process.env.PATH,LC_ALL:'C',PGDATABASE:endpoint.database,PGUSER:endpoint.role,
    PGCONNECT_TIMEOUT:'5',PGAPPNAME:'loomai-control-transfer',PGOPTIONS:'-c statement_timeout=120000 -c lock_timeout=5000'};
  if(endpoint.socket) {
    assert((side==='source'||config.lab===true) && path.isAbsolute(endpoint.socket) &&
      lstatSync(endpoint.socket).isDirectory(),'Only a local Unix socket is allowed for this operation');
    env.PGHOST=endpoint.socket;
  } else {
    assert(/^loomai-staging-control\.[a-z0-9]+\.eu-north-1\.rds\.amazonaws\.com$/.test(endpoint.host),
      'Expected the staging-only Stockholm RDS endpoint');
    assert(endpoint.passFile,'External targets require a private PostgreSQL password file');
    env.PGHOST=endpoint.host;
    env.PGSSLMODE='verify-full';
    env.PGSSLROOTCERT=realpathSync(endpoint.ca);
  }
  assert(!config.lab || (config.source.socket && config.target.socket),'Lab mode cannot access AWS');
  if(endpoint.passFile) env.PGPASSFILE=privatePath(endpoint.passFile);
  function exec(cmd,args,input) {
    try {
      return execFileSync(cmd,args,{env,input,encoding:'utf8',timeout:900000,
        maxBuffer:4*1024*1024,stdio:['pipe','pipe','pipe']}).trim();
    } catch (error) {
      if(config.lab && error.stderr)throw new Error(error.stderr.split('\n')[0]);
      throw Error(cmd+' failed for '+side+'; check tools, endpoint, TLS, schema and grants');
    }
  }
  const query=q=>exec('psql',['-XAtqw','-v','ON_ERROR_STOP=1'],
    'BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY; SET LOCAL TIME ZONE \'UTC\';\n'+q+'\nROLLBACK;');
  const verify=()=>verifyEndpoint(endpoint,query);
  const inspectQuery=side==='target' && !config.lab
    ? q=>query(`SET LOCAL ROLE ${config.service}_owner;\n`+q) : query;
  return {query,inspectQuery,exec,verify};
}

export function verifyEndpoint(endpoint,query) {
    const secure=endpoint.socket?'true':'(select ssl from pg_stat_ssl where pid=pg_backend_pid())';
    const rows=query(`SELECT current_database()='${endpoint.database}' AND current_user='${endpoint.role}'
        AND ${secure} AND current_setting('server_encoding')='UTF8'
        AND current_setting('server_version_num')::int BETWEEN 160000 AND 189999;
      SELECT count(*) FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND nspname NOT LIKE 'pg_%';
      SELECT count(*) FROM pg_class WHERE relnamespace='public'::regnamespace AND relkind NOT IN ('r','i','S');
      SELECT count(*) FROM pg_largeobject_metadata;
      SELECT count(*) FROM pg_proc WHERE pronamespace='public'::regnamespace AND prosecdef;
      SELECT count(*) FROM pg_extension WHERE extname<>'plpgsql';`);
    assert(rows==='t\n0\n0\n0\n0\n0','Endpoint identity, version or data boundary failed');
}

// Perform these operations only on the reviewed, isolated restore target.
export function targetIdentity(service,db) {
  assert(['platform','operations'].includes(service));
  const {runtime,database,other}=services[service];
  const owner=service+'_owner';
  const identity=db.query(`SELECT current_database()='${database}' AND current_user='${service}_migrate'
    AND pg_has_role(current_user,'${owner}','SET')
    AND NOT has_database_privilege(current_user,'${other}','CONNECT')
    AND NOT has_database_privilege('${runtime}','${other}','CONNECT')
    AND NOT has_database_privilege('${runtime}',current_database(),'CREATE')
    AND NOT pg_has_role('${runtime}','${owner}','MEMBER')
    AND NOT (rolsuper OR rolcreaterole OR rolcreatedb OR rolbypassrls OR rolreplication)
    FROM pg_roles WHERE rolname='${runtime}';`);
  assert.equal(identity,'t','Wrong owner or cross-service privilege');
}

export function targetPrivileges(service,db,initialize=false) {
  targetIdentity(service,db);
  const {runtime}=services[service];
  const owner=service+'_owner';
  if(initialize) db.exec('psql',['-Xqtw','-v','ON_ERROR_STOP=1'],`BEGIN;
    SET LOCAL ROLE ${owner};
    REVOKE ALL ON SCHEMA public FROM PUBLIC;
    GRANT USAGE ON SCHEMA public TO ${runtime};
    GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO ${runtime};
    GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ${runtime};
    REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM ${runtime};
    ANALYZE;
    COMMIT;`);
  const grants=db.query(`SET LOCAL ROLE ${owner};
    SELECT NOT has_schema_privilege('${runtime}','public','CREATE') AND
      has_schema_privilege('${runtime}','public','USAGE') AND
      NOT has_table_privilege('${runtime}','public.flyway_schema_history','INSERT,UPDATE,DELETE') AND
      NOT EXISTS (SELECT FROM pg_class WHERE relnamespace='public'::regnamespace AND relkind='r'
        AND (relowner<>'${owner}'::regrole OR NOT has_table_privilege('${runtime}',oid,'SELECT')));`);
  assert.equal(grants,'t','Incorrect restored ownership, history or role grants');
}

export function inspect(db,catalog) {
  db.verify();
  validateInventory(JSON.parse(db.inspectQuery(inventorySql)),catalog);
  assert.equal(db.inspectQuery('SELECT count(*) FROM public.flyway_schema_history WHERE NOT success;'),'0');
  const selects=catalog.tables.map(table=>{
    assert(simple(table),'Invalid table identifier');
    return `SELECT '${table}',count(*),coalesce(md5(string_agg(h,'' ORDER BY h COLLATE "C")),'empty')
      FROM (SELECT md5(row_to_json(r)::text) AS h FROM public."${table}" r) t;`;
  });
  for(const name of Object.keys(catalog.sequences).sort()) {
    assert(simple(name),'Invalid sequence identifier');
    selects.push(`SELECT '${name}',last_value,is_called FROM public."${name}";`);
  }
  // Only a digest of the canonical row multiset leaves the tool. Never print individual rows.
  return sha(db.inspectQuery(selects.join('\n')));
}

function fenced(db) {
  assert.equal(db.query(`SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
    AND pid<>pg_backend_pid() AND backend_type='client backend';`),'0','Drain all writer sessions first');
}

// This path copies a whole schema. It cannot apply the independent archive's
// history filter, so require an already separated source before exporting.
export function requireControlOnly(service,db) {
  if(service==='operations')return;
  assert.equal(service,'platform');
  const result=db.query(`SELECT
    NOT EXISTS (SELECT FROM public.thinker_issue_sessions)
    AND NOT EXISTS (SELECT FROM public.thinker_session_audit_events)
    AND NOT EXISTS (SELECT FROM public.thinker_evidence_items)
    AND NOT EXISTS (SELECT FROM public.thinker_resolution_plans)
    AND NOT EXISTS (SELECT FROM public.resolver_intent_proposals)
    AND NOT EXISTS (SELECT FROM public.resolver_policy_decisions)
    AND NOT EXISTS (SELECT FROM public.resolver_dry_runs)
    AND NOT EXISTS (SELECT FROM public.resolver_executions)
    AND NOT EXISTS (SELECT FROM public.platform_authoring_sessions)
    AND NOT EXISTS (SELECT FROM public.platform_secrets WHERE secret_value NOT LIKE 'loomai-secret:v1:%');`);
  assert.equal(result,'t','Separate session, action history or unprotected credentials before a full-schema transfer');
}

export function runTransfer(config,command,catalog=catalogs[config.service]) {
  const source=connection(config,'source');
  const before=inspect(source,catalog);
  if(command==='inspect')return {service:config.service,tables:catalog.tables.length,signature:before};
  assert(['copy-frozen','verify'].includes(command),'Unknown transfer command');
  const target=connection(config,'target');
  target.verify();
  if(!config.lab)targetIdentity(config.service,target);
  assert.notEqual(config.source.socket??config.source.host,config.target.socket??config.target.host,
    'Source and destination must be distinct');
  if(command==='copy-frozen') {
    assert(config.reviewedSignature===before && config.sourceFenced===true &&
      config.dataClassificationApproved===true,'Review the frozen source and data boundary before copying');
    fenced(source);fenced(target);
    if(!config.lab)requireControlOnly(config.service,source);
    assert.equal(target.query(`SELECT (SELECT count(*) FROM pg_class WHERE relnamespace='public'::regnamespace)
      + (SELECT count(*) FROM pg_proc WHERE pronamespace='public'::regnamespace);`),'0','Destination must be empty');
    const dir=realpathSync(config.privateScratch);
    assert(lstatSync(dir).isDirectory() && !(lstatSync(dir).mode & 0o077),'Scratch storage must be private');
    const archive=path.join(dir,config.service+'.dump');
    closeSync(openSync(archive,'wx',0o600));
    source.exec('pg_dump',['-w','-Fc','--schema=public','--no-privileges','--no-owner','--file',archive]);
    fenced(source);
    assert.equal(inspect(source,catalog),before,'Source changed during export');
    // An explicit --schema=public dump includes CREATE SCHEMA public even on a pristine target.
    const toc=source.exec('pg_restore',['--list',archive]).split('\n');
    const entries=toc.filter(line=>!/^\d+; \d+ \d+ (SCHEMA - public |COMMENT - SCHEMA public )/.test(line));
    writeFileSync(archive+'.list',entries.join('\n')+'\n',{flag:'wx',mode:0o600});
    target.exec('pg_restore',['-w','--use-list',archive+'.list','--exit-on-error','--single-transaction','--no-owner','--no-privileges',
      ...(config.lab?[]:['--role',config.service+'_owner']),
      '--dbname',config.target.database,archive]);
  }
  if(!config.lab)targetPrivileges(config.service,target,command==='copy-frozen');
  assert.equal(inspect(target,catalog),before,'Target differs from source; no cutover');
  assert.equal(inspect(source,catalog),before,'Source changed; no cutover');
  return {service:config.service,verified:true,tables:catalog.tables.length,signature:before};
}

if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href) {
  try {
    const config=JSON.parse(readFileSync(privatePath(process.argv[3]),'utf8'));
    console.log(JSON.stringify(runTransfer(config,process.argv[2])));
  } catch(error) {
    console.error('Transfer stopped: '+(error instanceof assert.AssertionError?error.message.split('\n')[0]:'Check private descriptor, endpoints, tooling and permissions.'));
    process.exitCode=1;
  }
}
