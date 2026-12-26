// Non-Docker precheck: run a compiled backend against loopback TLS PostgreSQL, without starting HTTP.
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {mkdtempSync,rmSync} from 'node:fs';
import {createServer} from 'node:net';
import {once} from 'node:events';

const classpath=process.argv[2];
assert(classpath,'Supply the compiled backend runtime classpath, including migrations');
const temp=mkdtempSync('/tmp/loomai-pg-tls-');
const exec=(name,args,input)=>execFileSync(name,args,{cwd:temp,input,encoding:'utf8',timeout:120000,stdio:['pipe','pipe','pipe']}).trim();
const pass=randomBytes(20).toString('hex');
let started=false;
try {
  const listener=createServer().listen(0,'127.0.0.1');
  await once(listener,'listening');
  const port=String(listener.address().port);
  listener.close();
  exec('openssl',['req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=localhost',
    '-addext','subjectAltName=DNS:localhost','-keyout','postgres.key','-out','postgres.pem']);
  exec('initdb',['-D','pg','-U','lab_admin','--locale=C','--encoding=UTF8','--auth-host=scram-sha-256',
    '--auth-local=trust','--no-sync'],pass+'\n');
  exec('pg_ctl',['-D','pg','-l','postgres.log','-w','-o',
    `-k ${temp} -p ${port} -c listen_addresses=127.0.0.1 -c shared_buffers=8MB -c max_connections=10 -c ssl=on -c ssl_cert_file=${temp}/postgres.pem -c ssl_key_file=${temp}/postgres.key`,'start']);
  started=true;
  const sql=q=>exec('psql',['-XAtq','-h',temp,'-p',port,'-U','lab_admin','-d','postgres','-v','ON_ERROR_STOP=1'],q);
  sql(`CREATE ROLE loomai_owner LOGIN PASSWORD '${pass}';
    ALTER DATABASE postgres OWNER TO loomai_owner;
    GRANT CREATE,USAGE ON SCHEMA public TO loomai_owner;`);
  const migrate=host=>exec('java',['-cp',classpath,'com.ai.fabric.platform.backend.PlatformBackendApplication',
    '--migrate-installation-database',`jdbc:postgresql://${host}:${port}/postgres?sslmode=verify-full&sslrootcert=${temp}/postgres.pem&connectTimeout=5`,'loomai_owner'],pass);
  assert.throws(()=>migrate('127.0.0.1'));
  assert.equal(sql("SELECT to_regclass('public.flyway_schema_history') IS NULL;"),'t');
  migrate('localhost');
  const rows=sql("SELECT count(*) FROM public.flyway_schema_history WHERE success;");
  assert(Number(sql("SELECT count(*) FROM public.flyway_schema_history WHERE type='JDBC';"))>=7,
    'The classpath must include Java migrations, not only SQL resources');
  assert(Number(rows)>0);
  migrate('localhost');
  assert.equal(sql("SELECT count(*) FROM public.flyway_schema_history;"),rows);
  assert.equal(sql("SELECT initialized FROM public.platform_local_installation WHERE id='local';"),'f');
  console.log(rows+' migrations, repeat invocation and incorrect TLS hostname refusal passed');
} finally {
  if(started)exec('pg_ctl',['-D','pg','-w','stop']);
  rmSync(temp,{recursive:true,force:true});
}
