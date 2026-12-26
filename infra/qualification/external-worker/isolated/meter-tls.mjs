// Networkless ProdUS fixture only. The test JVM trusts these two leaf certificates
// instead of system roots. No system, browser or public server trust is changed.
import { randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { writeFileSync, lstatSync, existsSync } from 'node:fs';
import { join } from 'node:path';
const dir = process.argv[2];
const st = lstatSync(dir);
if (!st.isDirectory() || st.uid !== process.getuid() || st.mode & 0o077) throw Error('Private working directory required');
if (['meter.p12','pilot-trust.p12','pilot-trust.pass','meter.crt'].some(k=>existsSync(join(dir,k))))
  throw Error('Existing pilot TLS files');
process.umask(0o077);
const password = randomBytes(32).toString('hex');
const keytool = (...args) => execFileSync(join(process.env.JAVA_HOME,'bin/keytool'),
  [...args,'-storetype','PKCS12','-storepass:env','PILOT_PASS'],{cwd:dir,env:{PILOT_PASS:password},stdio:'pipe'});
keytool('-genkeypair','-alias','meter','-keyalg','EC','-groupname','secp256r1','-keystore','meter.p12',
  '-dname','CN=Networkless synthetic meter','-ext','SAN=dns:api.openai.com','-validity','1');
keytool('-exportcert','-alias','meter','-keystore','meter.p12','-file','meter.crt');
for(const name of ['meter','receiver']) {
  keytool('-importcert','-noprompt','-alias',name,'-file',name+'.crt','-keystore','pilot-trust.p12');
}
writeFileSync(join(dir,'pilot-trust.pass'),password,{flag:'wx'});
