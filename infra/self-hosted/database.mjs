import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {createHash, X509Certificate} from 'node:crypto';
import {chmodSync, chownSync, lstatSync, readFileSync, realpathSync, writeFileSync} from 'node:fs';
import path from 'node:path';

export const external = config => config.platformDatabase?.mode === 'external-postgres';
const name = value => typeof value === 'string' && /^[a-z][a-z0-9_]{0,62}$/.test(value);
const file = value => typeof value === 'string' && path.isAbsolute(value) &&
  path.resolve(value) === value && !/[\r\n,:]/.test(value);

export function validateDatabase(input) {
  const db = input.platformDatabase;
  if (input.schemaVersion === 1) {
    assert(db === undefined, 'Use schemaVersion 2 for database selection');
    return;
  }
  if (!db && input.mode === 'lab') return;
  assert(db && ['external-postgres','local-postgres'].includes(db.mode),
    'Configure external PostgreSQL, or explicitly select local-postgres');
  if (!external(input)) {
    assert.deepEqual(Object.keys(db), ['mode'], 'Local database cannot accept external settings');
    return;
  }
  const allowed = ['mode','host','port','database','appRole','passwordFile','tls','operation','migrationRole','migrationPasswordFile','labNetwork'];
  assert(Object.keys(db).every(k=>allowed.includes(k)), 'Unknown external database setting');
  assert(['initialize-empty','attach-existing'].includes(db.operation), 'Choose a database operation');
  assert(typeof db.host==='string' && db.host.length<=253 &&
    db.host.split('.').every(label=>/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label)) &&
    !['localhost','platform-postgres','coolify-postgres'].includes(db.host) &&
    !/^[0-9.]+$/.test(db.host), 'Use the certificate DNS name, not a JDBC URL or IP');
  assert(Number.isInteger(db.port) && db.port>=1 && db.port<=65535, 'Invalid database port');
  assert(name(db.database) && !['postgres','template0','template1','coolify'].includes(db.database) &&
    name(db.appRole) && db.appRole!=='postgres', 'Expected a dedicated database and application role');
  assert(db.tls?.mode==='verify-full' && file(db.tls.caFile) && Object.keys(db.tls).length===2 &&
    file(db.passwordFile), 'External PostgreSQL requires a CA, verify-full and a private password file');
  if (db.operation==='initialize-empty') {
    assert(name(db.migrationRole) && db.migrationRole!=='postgres' && db.migrationRole!==db.appRole &&
      file(db.migrationPasswordFile) && db.migrationPasswordFile!==db.passwordFile, 'A separate migration role and password file are required');
  } else {
    assert(!db.migrationRole && !db.migrationPasswordFile, 'Never pass migration credentials for recovery');
  }
  if (db.labNetwork!==undefined)
    assert(input.mode==='lab' && /^loomai-db-lab-[a-z0-9-]+$/.test(db.labNetwork),'Unexpected lab network');
}

export function credential(fileName) {
  const stat = lstatSync(fileName);
  assert(stat.isFile() && !(stat.mode & 0o077) && stat.size<=4096,'Use a private database password file');
  const value=readFileSync(fileName,'utf8').replace(/\r?\n$/,'');
  assert(value.length && !/[\r\n\0]/.test(value),'Expected a single non-empty password line');
  return value;
}

export function stageDatabase(db, state) {
  const ca=readFileSync(db.tls.caFile,'utf8');
  assert(lstatSync(db.tls.caFile).isFile() && !ca.includes('PRIVATE KEY') &&
    new X509Certificate(ca).ca, 'Invalid database CA bundle');
  const cert=path.join(state,'platform-root.pem'), secret=path.join(state,'platform-password');
  writeFileSync(cert,ca,{flag:'wx',mode:0o644});
  chmodSync(cert,0o644);
  writeFileSync(secret,credential(db.passwordFile),{flag:'wx',mode:0o600});
  // The API runs as uid 10010. Only this file (not its private parent) is bind-mounted.
  if (process.getuid?.()===0) chownSync(secret,10010,0);
}

export function databaseEnv(db) {
  return {PLATFORM_DB_USERNAME:db.appRole,
    PLATFORM_DB_URL:`jdbc:postgresql://${db.host}:${db.port}/${db.database}?sslmode=verify-full&sslrootcert=/run/platform-root.pem&connectTimeout=5`};
}

function clientArgs(rt) {
  const db=rt.config.platformDatabase;
  return ['--context',rt.config.dockerContext,'run','--rm','--pull','never','-i','--read-only','--cap-drop=ALL',
    '--security-opt=no-new-privileges','--network',db.labNetwork??'bridge',
    '--mount',`type=bind,src=${realpathSync(path.join(rt.state,'platform-root.pem'))},dst=/run/platform-root.pem,readonly`];
}

export function pgClient(rt, args, {migration=false,stdio,input}={}) {
  const db=rt.config.platformDatabase;
  const env={...process.env, PGHOST:db.host, PGPORT:String(db.port), PGDATABASE:db.database,
    PGUSER:migration?db.migrationRole:db.appRole, PGSSLMODE:'verify-full', PGCONNECT_TIMEOUT:'5',
    PGSSLROOTCERT:'/run/platform-root.pem', PGPASSWORD:credential(migration?db.migrationPasswordFile:path.join(rt.state,'platform-password'))};
  delete env.DOCKER_HOST; delete env.DOCKER_CONTEXT;
  const flags=['PGHOST','PGPORT','PGDATABASE','PGUSER','PGSSLMODE','PGSSLROOTCERT','PGCONNECT_TIMEOUT','PGPASSWORD'].flatMap(k=>['-e',k]);
  const res=spawnSync('docker',[...clientArgs(rt),...flags,rt.clientImage,...args],
    {env,stdio,input,encoding:'utf8',timeout:900000});
  assert(res.status===0,'External PostgreSQL command failed: '+args[0]+' (verify TLS, permissions and endpoint)');
  return res.stdout?.trim();
}

export function sql(rt, query, migration=false) {
  return pgClient(rt,['psql','-XAtq','-v','ON_ERROR_STOP=1'],{input:query,migration});
}

function marker(rt) {
  const proof=createHash('sha256').update(rt.identity.installationId).update('\0')
    .update(rt.backend.LOOMAI_INSTALLATION_ENCRYPTION_KEY).digest('hex');
  return proof;
}

export function probe(rt) {
  const db=rt.config.platformDatabase;
  const result=sql(rt,`BEGIN READ ONLY;
    SELECT current_database()='${db.database}' AND current_user='${db.appRole}'
      AND current_setting('server_version_num')::int BETWEEN 160000 AND 189999
      AND current_setting('server_encoding')='UTF8' AND current_schema()='public'
      AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
      AND NOT has_database_privilege(current_user,current_database(),'CREATE')
      AND NOT has_schema_privilege(current_user,'public','CREATE')
      AND (SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid())
      FROM pg_roles WHERE rolname=current_user;
    SELECT CASE WHEN EXISTS (SELECT FROM pg_namespace WHERE nspname='loomai_installer') THEN 'claimed'
      WHEN EXISTS (SELECT FROM pg_class c JOIN pg_namespace n ON c.relnamespace=n.oid
        WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%')
        OR EXISTS (SELECT FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND nspname NOT LIKE 'pg_%')
        OR EXISTS (SELECT FROM pg_proc WHERE pronamespace='public'::regnamespace)
        THEN 'foreign' ELSE 'empty' END;
    ROLLBACK;`);
  const [ok, status]=result.split('\n');
  assert(ok==='t','External database identity, encoding, version, TLS or role boundary failed');
  if (status==='empty') {
    assert(db.operation==='initialize-empty' && !rt.initialized,'Cannot attach an empty database');
    return status;
  }
  assert(status==='claimed','Refusing to initialize a nonempty database');
  const match=sql(rt,`SELECT proof='${marker(rt)}' FROM loomai_installer.identity`);
  assert(match==='t','Database is bound to a different installation or encryption key');
  if (rt.initialized || db.operation==='attach-existing') {
    assert(sql(rt,`SELECT initialized AND admin_user_id IS NOT NULL AND owner_user_id IS NOT NULL
      FROM public.platform_local_installation WHERE id='local'`)==='t','Existing installation is not initialized');
  }
  return status;
}

// A dedicated, non-serving invocation of the signed backend runs its own Flyway migrations.
export function initializeExternal(rt) {
  const db=rt.config.platformDatabase;
  const status=probe(rt);
  if (rt.initialized || db.operation==='attach-existing') return;
  assert(sql(rt,`SELECT current_user='${db.migrationRole}' AND NOT (rolsuper OR rolcreatedb OR rolcreaterole
    OR rolbypassrls OR rolreplication) AND has_database_privilege(current_user,current_database(),'CREATE')
    AND has_schema_privilege(current_user,'public','CREATE') FROM pg_roles WHERE rolname=current_user;`,true)==='t',
    'Use a dedicated migration role, not the master credential');
  if (status==='empty') {
    sql(rt,`BEGIN;
      CREATE SCHEMA loomai_installer;
      CREATE TABLE loomai_installer.identity (singleton boolean PRIMARY KEY CHECK(singleton), proof text NOT NULL);
      INSERT INTO loomai_installer.identity VALUES (true,'${marker(rt)}');
      GRANT USAGE ON SCHEMA loomai_installer TO "${db.appRole}";
      GRANT SELECT ON loomai_installer.identity TO "${db.appRole}";
      COMMIT;`,true);
  }
  const result=spawnSync('docker',[...clientArgs(rt),'--tmpfs','/tmp:rw,nosuid,size=64m','--entrypoint','java',rt.config.images.backend,
    '-jar','/app/platform-backend.jar','--migrate-installation-database',databaseEnv(db).PLATFORM_DB_URL,db.migrationRole],
    {timeout:300000,input:credential(db.migrationPasswordFile),encoding:'utf8'});
  assert(result.status===0,'External schema migration failed; no API started');
  sql(rt,`BEGIN;
    GRANT USAGE ON SCHEMA public TO "${db.appRole}";
    GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO "${db.appRole}";
    REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM "${db.appRole}";
    GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO "${db.appRole}";
    COMMIT;`,true);
  probe(rt);
}
