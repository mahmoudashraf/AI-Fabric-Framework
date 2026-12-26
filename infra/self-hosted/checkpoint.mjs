import {spawnSync} from 'node:child_process';
import {createHash,randomUUID} from 'node:crypto';
import {closeSync,copyFileSync,createReadStream,existsSync,lstatSync,mkdirSync,openSync,readFileSync,readdirSync,renameSync,statfsSync} from 'node:fs';
import path from 'node:path';
import {fail,json,privateWrite} from './lib.mjs';
import {external,pgClient,probe,sql} from './database.mjs';

const remote=(rt,service)=>service==='platform-postgres' && external(rt.config);

function readSql(rt,service,user,db,query) {
  return remote(rt,service) ? sql(rt,query) :
    rt.exec(service,['psql','-XAt','-v','ON_ERROR_STOP=1','-U',user,'-d',db,'-c',query]);
}

function pg(rt,service,user,db,args,stdio) {
  if(remote(rt,service)) {
    const command=args[0]==='pg_dump' ? ['pg_dump','-Fc','--schema=public','--schema=loomai_installer','--no-acl'] : args;
    return pgClient(rt,command,{stdio});
  }
  const id=rt.container(service).Id;
  const result=spawnSync('docker',['--context',rt.config.dockerContext,'exec','-i',id,...args],
    {stdio,timeout:900000,env:{...process.env,DOCKER_HOST:'',DOCKER_CONTEXT:rt.config.dockerContext}});
  fail(result.status===0,'PostgreSQL checkpoint failed: '+service+' '+args[0]);
}
const databases=[['platform-postgres','platform','loomai'],['coolify-postgres','coolify','coolify']];
async function checksum(file) {
  const hash=createHash('sha256');
  for await(const chunk of createReadStream(file))hash.update(chunk);
  return hash.digest('hex');
}
function streamFile(file,mode,fn) {
  const fd=openSync(file,mode,0o600);
  try{fn(fd);}finally{closeSync(fd);}
}
export function schema(rt) {
  const output=readSql(rt,'platform-postgres','platform','loomai',
    "SELECT installed_rank, version, script, checksum, success FROM public.flyway_schema_history ORDER BY installed_rank");
  fail(output && output.split('\n').every(line=>line.endsWith('|t')),'Installation has incomplete migrations');
  return createHash('sha256').update(output).digest('hex');
}
export async function backup(rt) {
  rt.ownership();
  if(external(rt.config))probe(rt);
  const root=path.join(rt.state,'checkpoints');
  if(!existsSync(root))mkdirSync(root,{mode:0o700});
  fail(lstatSync(root).isDirectory() && !(lstatSync(root).mode&0o077),'Unsafe checkpoint folder');
  const id=randomUUID(),folder=path.join(root,'.pending-'+id);
  mkdirSync(folder,{mode:0o700});
  let needed=64*1024**2;
  for(const [service,user,db] of databases) {
    const size=Number(readSql(rt,service,user,db,'SELECT pg_database_size(current_database())'));
    fail(size>0,'Unable to estimate checkpoint size');needed+=size;
  }
  const disk=statfsSync(root);
  fail(disk.bavail*disk.bsize>needed,'Insufficient space for the maintenance backup');
  for(const [service,user,db] of databases) {
    const file=path.join(folder,db+'.dump');
    streamFile(file,'wx',fd=>pg(rt,service,user,db,['pg_dump','-Fc','-U',user,'-d',db],['ignore',fd,'pipe']));
    streamFile(file,'r',fd=>pg(rt,service,user,db,['pg_restore','--exit-on-error','--file=/dev/null'],[fd,'ignore','pipe']));
  }
  const privateRoot=path.join(rt.state,'recovery-state');
  if(!existsSync(privateRoot))mkdirSync(privateRoot,{mode:0o700});
  fail(lstatSync(privateRoot).isDirectory() && !(lstatSync(privateRoot).mode&0o077),'Unsafe recovery state folder');
  const separate=path.join(privateRoot,id);
  mkdirSync(separate,{mode:0o700});
  for(const name of readdirSync(rt.state)) {
    const file=path.join(rt.state,name);
    if(!name.startsWith('.') && lstatSync(file).isFile() && !name.endsWith('.log'))
      copyFileSync(file,path.join(separate,name));
  }
  const files={};
  for(const name of readdirSync(folder))files[name]=await checksum(path.join(folder,name));
  const record={id,at:new Date().toISOString(),installationId:rt.identity.installationId,schema:schema(rt),
    scope:'control-databases-only',files};
  privateWrite(folder,'checkpoint.json',json(record),true);
  renameSync(folder,path.join(root,id));
  console.log('Verified control-plane backup: '+id);
  console.log('Keep recovery-state/'+id+' encrypted separately from database dumps.');
  return record;
}
export async function testRestore(rt,id) {
  fail(/^[0-9a-f-]{36}$/.test(id),'Use a checkpoint ID');
  const folder=path.join(rt.state,'checkpoints',id);
  const record=JSON.parse(readFileSync(path.join(folder,'checkpoint.json')));
  fail(record.id===id && record.installationId===rt.identity.installationId,'Backup ownership mismatch');
  for(const [name,digest] of Object.entries(record.files)) {
    const file=path.join(folder,name);
    fail(path.basename(name)===name && lstatSync(file).isFile() && await checksum(file)===digest,'Backup checksum mismatch');
  }
  for(const [service,user,db] of databases) {
    const name='restore_test_'+randomUUID().replaceAll('-','');
    const file=path.join(folder,db+'.dump');
    fail(record.files[db+'.dump'],'Missing backup');
    if(remote(rt,service)) {
      scratchRestore(rt,file,record.schema);
      continue;
    }
    rt.exec(service,['createdb','-U',user,name]);
    try {
      streamFile(file,'r',fd=>pg(rt,service,user,db,['pg_restore','--exit-on-error','-U',user,'-d',name],[fd,'ignore','pipe']));
      const tables=rt.exec(service,['psql','-XAt','-U',user,'-d',name,'-c',"SELECT count(*) FROM pg_tables WHERE schemaname='public'"]);
      fail(Number(tables)>0,'Restored an empty database');
    } finally {
      rt.exec(service,['dropdb','-U',user,name]);
    }
  }
  console.log('Both dumps restored into isolated temporary databases. Running data unchanged.');
}

// No cloud CREATE DATABASE grant, network or host mounts. Credentials never enter scratch.
export function scratchRestore(rt,file,expectedSchema) {
  const id=rt.docker('run','--rm','--pull','never','-d','--network','none','--memory','512m',
    '--label','loomai.restore='+rt.identity.installationId,'-e','POSTGRES_HOST_AUTH_METHOD=trust',rt.clientImage);
  fail(/^[0-9a-f]{64}$/.test(id),'Unexpected scratch database identity');
  try {
    rt.docker('exec',id,'sh','-ec','for i in $(seq 1 60); do pg_isready -h 127.0.0.1 -U postgres && exit 0; sleep 1; done; exit 1');
    // Only the newly created, networkless scratch instance receives this command.
    rt.docker('exec',id,'psql','-X','-U','postgres','-c','DROP SCHEMA public RESTRICT');
    streamFile(file,'r',fd=>{
      const result=spawnSync('docker',['--context',rt.config.dockerContext,'exec','-i',id,'pg_restore',
        '--exit-on-error','--no-owner','--no-acl','-U','postgres','-d','postgres'],{stdio:[fd,'ignore','pipe'],timeout:900000});
      fail(result.status===0,'Scratch restore failed');
    });
    const check=query=>rt.docker('exec',id,'psql','-XAt','-U','postgres','-c',query);
    const output=check('SELECT installed_rank, version, script, checksum, success FROM public.flyway_schema_history ORDER BY installed_rank');
    fail(createHash('sha256').update(output).digest('hex')===expectedSchema &&
      check("SELECT initialized FROM public.platform_local_installation WHERE id='local'")==='t' &&
      check('SELECT proof FROM loomai_installer.identity')===sql(rt,'SELECT proof FROM loomai_installer.identity'),
      'Scratch restore did not match this installation');
  } finally {
    rt.docker('rm','-f',id);
  }
}
