// On-demand Docker Desktop test. Nothing is pulled and no AWS account is used.
import assert from 'node:assert/strict';
import {randomBytes} from 'node:crypto';
import {mkdirSync,mkdtempSync,rmSync,writeFileSync,readFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import path from 'node:path';
import {attach,recordSchema} from '../attach.mjs';
import {backup,testRestore} from '../checkpoint.mjs';
import {initializeExternal,probe,sql} from '../database.mjs';
import {prepare,release,run,runtime} from '../lib.mjs';
import {bootstrap,platformBase,request} from '../provisioner.mjs';

const image=process.argv[2];
assert(/^sha256:[0-9a-f]{64}$/.test(image),'Supply the freshly built backend Docker image ID');
const docker=(...args)=>run('docker',['--context','desktop-linux',...args]);
const context=JSON.parse(run('docker',['context','inspect','desktop-linux']))[0];
assert(context.Endpoints.docker.Host.startsWith('unix://'));
for(const ref of [image,release.postgresClient,release.images.coolifyPostgres])docker('image','inspect',ref);
const root=mkdtempSync(path.join(tmpdir(),'loomai-pg-'));
const cert=path.join(root,'cert');
const net='loomai-db-lab-'+randomBytes(6).toString('hex');
const password=()=>randomBytes(24).toString('hex');
const app=password(),owner=password(),host='control.database.test';
const db={mode:'external-postgres',operation:'initialize-empty',host,database:'loomai',appRole:'loomai_app',
  port:5432,passwordFile:path.join(root,'app'),migrationRole:'loomai_owner',migrationPasswordFile:path.join(root,'ddl'),
  tls:{mode:'verify-full',caFile:path.join(cert,'ca.pem')},labNetwork:net};
const config={schemaVersion:2,mode:'lab',project:net+'-app',dockerContext:'desktop-linux',
  workspaceName:'Control recovery test',ownerEmail:'owner@example.org',adminEmail:'admin@example.org',
  apiUrl:'http://127.0.0.1:29887',consoleUrl:'http://127.0.0.1:29886',ports:{api:29887,console:29886},
  publicDomainSuffix:'localhost',platformDatabase:db,images:{worker:image,console:image,backend:image}};
let network,server,rt;
try {
  mkdirSync(cert,{mode:0o700});
  writeFileSync(db.passwordFile,app,{mode:0o600});
  writeFileSync(db.migrationPasswordFile,owner,{mode:0o600});
  const openssl=(...args)=>run('openssl',args,{cwd:cert});
  openssl('req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=Temporary lab CA',
    '-addext','basicConstraints=critical,CA:TRUE','-keyout','ca.key','-out','ca.pem');
  openssl('req','-newkey','rsa:2048','-nodes','-subj','/CN='+host,'-keyout','db.key','-out','db.csr');
  writeFileSync(path.join(cert,'ext'),'subjectAltName=DNS:'+host+'\n');
  openssl('x509','-req','-in','db.csr','-CA','ca.pem','-CAkey','ca.key','-CAcreateserial','-days','1','-extfile','ext','-out','db.crt');
  rmSync(path.join(cert,'ca.key'));
  network=docker('network','create','--internal',net);
  server=docker('run','--rm','-d','--pull','never','--network',net,'--network-alias',host,
    '--network-alias','wrong.database.test','--tmpfs','/var/lib/postgresql:rw,size=256m',
    '--mount','type=bind,src='+cert+',dst=/cert,readonly','-e','POSTGRES_DB=loomai','-e','POSTGRES_PASSWORD='+password(),
    '--entrypoint','sh',release.postgresClient,'-ec',
    'install -m 600 -o postgres /cert/db.key /tmp/db.key\ninstall -m 644 /cert/db.crt /tmp/db.crt\nexec docker-entrypoint.sh postgres -c ssl=on -c ssl_key_file=/tmp/db.key -c ssl_cert_file=/tmp/db.crt');
  docker('exec',server,'sh','-ec','for i in $(seq 1 60); do pg_isready -h 127.0.0.1 -U postgres && exit 0; sleep 1; done; exit 1');
  run('docker',['--context','desktop-linux','exec','-i',server,'psql','-U','postgres','-d','loomai','-Xv','ON_ERROR_STOP=1'],
    {input:`CREATE ROLE loomai_app LOGIN PASSWORD '${app}';
      CREATE ROLE loomai_owner LOGIN PASSWORD '${owner}';
      ALTER DATABASE loomai OWNER TO loomai_owner;
      REVOKE CREATE ON SCHEMA public FROM PUBLIC;
      GRANT USAGE,CREATE ON SCHEMA public TO loomai_owner;`});
  const {state}=prepare(config,path.join(root,'state'));
  rt=runtime(state);
  rt.ownership();
  assert.equal(probe(rt),'empty');
  assert.throws(()=>probe({...rt,config:{...config,platformDatabase:{...db,host:'wrong.database.test'}}}));
  initializeExternal(rt);
  assert.throws(()=>probe({...rt,identity:{...rt.identity,installationId:'different'}}),/different installation/);
  assert.throws(()=>sql(rt,'CREATE TABLE public.unauthorized(id int)'));
  rt.compose('up','-d','--wait','--wait-timeout','300','--no-build','--pull','never','coolify-postgres','api');
  await bootstrap(rt);
  recordSchema(rt);
  rt=runtime(state);
  const login=async()=>{
    const {ownerEmail:email,ownerPassword:password}=JSON.parse(readFileSync(path.join(state,'first-admin.private.json')));
    const result=await request(rt,platformBase(rt),'/api/platform/auth/login',{method:'POST',body:{email,password}});
    assert(result.value.authenticated && result.value.role==='CUSTOMER_ADMIN');
    await request(rt,platformBase(rt),'/api/platform/auth/logout',{method:'POST',headers:{Cookie:result.response.headers.get('set-cookie').split(';')[0]}});
  };
  await login();
  rt.compose('stop','api');
  // Only a placeholder local controller database is needed for this isolated checkpoint test.
  rt.exec('coolify-postgres',['psql','-U','coolify','-d','coolify','-c','CREATE TABLE recovery_test (id int)']);
  const checkpoint=await backup(rt);
  await testRestore(rt,checkpoint.id);
  const existing={...db,operation:'attach-existing'};
  delete existing.migrationRole;
  delete existing.migrationPasswordFile;
  attach(rt,{sourceFenced:true,installationId:rt.identity.installationId,platformDatabase:existing});
  rt=runtime(state);
  assert.equal(probe(rt),'claimed');
  rt.compose('up','-d','--force-recreate','--wait','--wait-timeout','300','--pull','never','api');
  assert.equal((await request(rt,platformBase(rt),'/api/platform/installation')).value.setupRequired,false);
  await login();
  console.log('External TLS, owner login, permissions, scratch restore and reattach passed.');
} finally {
  if(rt){rt.ownership();rt.compose('down','--volumes');}
  if(server)docker('rm','-f',server);
  if(network)docker('network','rm',network);
  rmSync(root,{recursive:true,force:true});
}
