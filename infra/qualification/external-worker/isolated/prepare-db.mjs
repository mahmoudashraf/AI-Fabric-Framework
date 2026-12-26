// Fresh disposable data only. The two generated values stay inside the private working directory.
import { randomBytes, createHash } from 'node:crypto';
import { statSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { execFileSync } from 'node:child_process';
const dir = process.argv[2];
const info = statSync(dir);
if (!info.isDirectory() || info.uid !== process.getuid() || (info.mode & 0o077)) throw Error('Private directory required');
process.umask(0o077);
const password = resolve(dir,'postgres.pass');
const relay = randomBytes(36).toString('base64url');
writeFileSync(password,randomBytes(36).toString('base64url') + '\n',{flag:'wx'});
writeFileSync(resolve(dir,'produs.token'),relay,{flag:'wx'});
execFileSync('initdb',['-D',resolve(dir,'pg'),'-U','pilot','--pwfile='+password,'-A','scram-sha-256',
  '--encoding=UTF8','--locale=C'], {stdio:'ignore'});
console.log('sha256:'+createHash('sha256').update(relay).digest('hex'));
