// No connection options: use only an isolated PostgreSQL cluster and synthetic rows.
import {execFileSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {mkdtempSync, rmSync, statfsSync} from 'node:fs';
import {createServer} from 'node:net';
import {once} from 'node:events';
import {join, resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import {prepare} from './support-image-pair.mjs';

const fixture = fileURLToPath(new URL('SupportReleaseCheck.java', import.meta.url));
const checker = 'com.ai.fabric.runtime.documents.SupportReleaseCheck';

export async function rehearse(runtimeDirs) {
  const db = mkdtempSync('/tmp/loomai-doc-rehearsal-');
  let started = false;
  function exec(program, args, input) {
    return execFileSync(program, args, {
      cwd:db, input, timeout:90000, encoding:'utf8', stdio:['pipe', 'pipe', program === 'openssl' ? 'pipe' : 'inherit'],
      env:{PATH:process.env.PATH, HOME:db, LANG:'C', LC_ALL:'C'}
    }).trim();
  }
  try {
    const classpaths = {};
    for (const [kind, directory] of Object.entries(runtimeDirs)) {
      const out = join(db, 'classes-' + kind);
      const classpath = [join(directory,'BOOT-INF/classes'),join(directory,'BOOT-INF/lib/*')].join(':');
      exec('javac', ['-proc:none', '-cp', classpath, '-d', out, fixture]);
      classpaths[kind] = out + ':' + classpath;
    }
    const socket = createServer().listen(0, '127.0.0.1');
    await once(socket,'listening');
    const port = String(socket.address().port);
    socket.close();
    await once(socket, 'close');
    const password = randomBytes(20).toString('hex');
    exec('openssl', ['req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=127.0.0.1',
      '-addext','subjectAltName=IP:127.0.0.1','-keyout','server.key','-out','server.crt']);
    exec('initdb', ['-D','pg','-U','lab_admin','--locale=C','--encoding=UTF8','--auth-host=scram-sha-256',
      '--auth-local=trust','--no-sync']);
    exec('pg_ctl', ['-D','pg','-l','postgres.log','-w','-o',
      `-k ${db} -p ${port} -c listen_addresses=127.0.0.1 -c shared_buffers=8MB -c max_connections=10 -c ssl=on -c ssl_cert_file=${db}/server.crt -c ssl_key_file=${db}/server.key`, 'start']);
    started = true;
    exec('psql', ['-XAtq','-h',db,'-p',port,'-U','lab_admin','-d','postgres','-v','ON_ERROR_STOP=1'],
      `CREATE ROLE rehearsal LOGIN PASSWORD '${password}'; CREATE DATABASE rehearsal OWNER rehearsal;`);
    function run(kind, release, operation, rows, schema = 32) {
      const output = exec('java', ['-Xmx160m', '-cp', classpaths[kind], checker,
        port, release, operation, String(rows), String(schema)], password);
      console.log(kind + ' ' + output);
    }
    run('recovery', 'original', 'add', 14, 26);
    run('standard', 'candidate', 'empty', 14);
    run('standard', 'candidate', 'add', 28);
    run('standard', 'candidate', 'restart', 28);
    run('recovery', 'original', 'restart', 28);
    run('recovery', 'rollback', 'empty', 28);
    run('recovery', 'rollback', 'add', 42);
    run('standard', 'candidate', 'restart', 42);
  } finally {
    if (started) exec('pg_ctl', ['-D','pg','-w','stop']);
    rmSync(db, {recursive:true, force:true});
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const space = statfsSync('/tmp');
  if (space.bavail * space.bsize < 1500 * 1024 ** 2) throw new Error('Need 1500 MiB free for private extraction');
  const work = mkdtempSync('/tmp/loomai-doc-images-');
  try {
    for (const name of ['recovery','standard']) await prepare(work, name);
    await rehearse({recovery:join(work,'recovery'), standard:join(work,'standard')});
  } finally {
    rmSync(work, {recursive:true,force:true});
  }
}
