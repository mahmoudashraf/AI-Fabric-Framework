// Isolated ProdUS pilot only. Usage: node receiver.mjs prepare|serve|callback DIR
import { spawn, execFileSync } from 'node:child_process';
import { createHash, createHmac, randomBytes, timingSafeEqual, X509Certificate } from 'node:crypto';
import { once } from 'node:events';
import { linkSync, lstatSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { request } from 'node:http';
import { createServer } from 'node:https';
import { join, resolve } from 'node:path';
import { createSecureContext } from 'node:tls';
import { fileURLToPath } from 'node:url';
import { parseEnv } from 'node:util';

process.umask(0o077);
const host = '127.0.0.1';
const path = '/api/worker-runs/v1/bindings/pilot/events';
const java = process.env.JAVA_HOME || '/usr/local/Cellar/openjdk@21/21.0.9/libexec/openjdk.jdk/Contents/Home';
const backend = fileURLToPath(new URL('../../../../../ProdUS/backend/', import.meta.url));
const fresh = () => randomBytes(32).toString('hex');
const exists = file => lstatSync(file, { throwIfNoEntry: false });
const secretKeys = ['PILOT_STORE_PASSWORD', 'PILOT_MCP_KEY', 'PILOT_WORKER_SECRET',
  'PILOT_RUNTIME_SECRET', 'PILOT_BRIDGE_KEY'];

function requirePrivate(file, directory = false) {
  const st = exists(file);
  if (!st || st.uid !== process.getuid() || (st.mode & 0o077) ||
      !(directory ? st.isDirectory() : st.isFile() && st.nlink === 1)) {
    throw Error('Expected an owner-only ' + (directory ? 'directory (0700)' : 'file (0600)'));
  }
}

function settings(dir) {
  return {
    PILOT_PORT: '19573', PILOT_RUNTIME_PORT: '19444', PILOT_BINDING_ID: 'pilot',
    PILOT_APPLICATION_SUBJECT: 'produs-backend', PILOT_WORKER_KEY_ID: 'worker', PILOT_RUNTIME_KEY_ID: 'runtime',
    PILOT_KEYSTORE: join(dir, 'receiver.p12'), PILOT_TRUSTSTORE: join(dir, 'trust.p12'),
    PILOT_GRANT_FILE: join(dir, 'grant.json'),
  };
}

function prepare(dir) {
  const files = ['receiver.p12', 'receiver.crt', 'trust.p12', 'receiver.env'];
  if ([...files, 'grant.json', 'grant.json.owner.json'].some(name => exists(join(dir, name)))) {
    throw Error('Receiver artifacts already exist; use a fresh private directory');
  }
  const env = settings(dir);
  for (const key of secretKeys) env[key] = fresh();
  env.LOOMAI_WORKER_EVENT_SECRET = env.PILOT_WORKER_SECRET;
  env.LOOMAI_WORKER_DELIVERY_SECRET = env.PILOT_RUNTIME_SECRET;
  const tmp = mkdtempSync(join(dir, '.receiver-'));
  const keytool = (...args) => execFileSync(join(java, 'bin/keytool'), [
    ...args, '-storetype', 'PKCS12', '-storepass:env', 'PILOT_STORE_PASSWORD', '-alias', 'receiver',
  ], { cwd: tmp, stdio: 'pipe', env: { PILOT_STORE_PASSWORD: env.PILOT_STORE_PASSWORD } });
  try {
    keytool('-genkeypair', '-keystore', 'receiver.p12', '-keyalg', 'EC', '-groupname', 'secp256r1',
      '-dname', 'CN=review.test', '-validity', '1', '-ext', 'SAN=ip:127.0.0.1,dns:review.test');
    keytool('-exportcert', '-rfc', '-keystore', 'receiver.p12', '-file', 'receiver.crt');
    const cert = new X509Certificate(readFileSync(join(tmp, 'receiver.crt')));
    if (!cert.checkIP(host) || !cert.checkHost('review.test', { subject: 'never' })) throw Error('Missing TLS SAN');
    keytool('-importcert', '-noprompt', '-file', 'receiver.crt', '-keystore', 'trust.p12');
    keytool('-list', '-keystore', 'trust.p12');
    createSecureContext({ pfx: readFileSync(join(tmp, 'receiver.p12')), passphrase: env.PILOT_STORE_PASSWORD });
    const lines = Object.entries(env).map(([key, value]) =>
      key + '=' + (/^[a-zA-Z0-9_./:-]+$/.test(value) ? value : "'" + value + "'"));
    writeFileSync(join(tmp, 'receiver.env'), lines.join('\n') + '\n', { flag: 'wx' });
    // Publish the environment last; never replace files belonging to another session.
    for (const name of files) linkSync(join(tmp, name), join(dir, name));
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
  console.log('Prepared receiver.env, receiver.p12, receiver.crt and trust.p12 (one day, loopback only)');
}

function load(dir) {
  const file = join(dir, 'receiver.env');
  requirePrivate(file);
  const parsed = parseEnv(readFileSync(file, 'utf8'));
  const env = settings(dir);
  if (Object.keys(env).some(key => env[key] !== parsed[key])) throw Error('Wrong pilot settings or directory');
  for (const key of secretKeys) {
    if (!/^[a-f0-9]{64}$/.test(parsed[key])) throw Error('Missing or invalid ' + key);
    env[key] = parsed[key];
  }
  if (new Set(secretKeys.map(key => env[key])).size !== secretKeys.length ||
      parsed.LOOMAI_WORKER_EVENT_SECRET !== env.PILOT_WORKER_SECRET ||
      parsed.LOOMAI_WORKER_DELIVERY_SECRET !== env.PILOT_RUNTIME_SECRET) throw Error('Incorrect pilot key separation');
  requirePrivate(env.PILOT_KEYSTORE);
  requirePrivate(env.PILOT_TRUSTSTORE);
  return env;
}

async function serve(dir, env) {
  if (exists(env.PILOT_GRANT_FILE) || exists(env.PILOT_GRANT_FILE + '.owner.json')) throw Error('Grant files already exist');
  const build = { JAVA_HOME: java, PATH: join(java, 'bin') + ':' + process.env.PATH, HOME: process.env.HOME };
  const tmp = mkdtempSync(join(dir, '.classpath-'));
  let cp;
  try {
    const file = join(tmp, 'cp');
    execFileSync('mvn', ['-o', '-q', 'test-compile', 'dependency:build-classpath', '-DincludeScope=test',
      '-Dmdep.outputFile=' + file], { cwd: backend, env: build, stdio: 'inherit' });
    cp = 'target/test-classes:target/classes:' + readFileSync(file, 'utf8').trim();
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
  const { PILOT_BRIDGE_KEY, ...pilot } = env;
  const child = spawn(join(java, 'bin/java'), ['-Xmx420m', '-cp', cp, 'com.produs.review.ReviewPilot', 'serve'],
    { cwd: backend, stdio: 'inherit', env: { JAVA_HOME: java, PATH: build.PATH, ...pilot } });
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP']) process.once(signal, () => child.kill(signal));
  const [code, signal] = await once(child, 'exit');
  process.exitCode = code ?? (signal === 'SIGINT' ? 130 : 1);
}

// Authenticate the immutable wire bytes. The Brain still verifies the signature, nonce and job scope.
function verifiedHeaders(req, body, env) {
  const headers = {};
  for (const suffix of ['key-id', 'timestamp', 'nonce', 'signature']) {
    const name = 'x-loomai-' + suffix;
    const values = req.headersDistinct[name];
    if (values?.length !== 1) return;
    headers[name] = values[0];
  }
  const time = headers['x-loomai-timestamp'], nonce = headers['x-loomai-nonce'];
  const signature = headers['x-loomai-signature'];
  if (headers['x-loomai-key-id'] !== env.PILOT_WORKER_KEY_ID || !/^\d{10}$/.test(time) ||
      Math.abs(Math.floor(Date.now() / 1000) - Number(time)) > 300 || !/^[a-zA-Z0-9_-]{16,128}$/.test(nonce) ||
      !/^[a-zA-Z0-9_-]{43}$/.test(signature)) return;
  const digest = createHash('sha256').update(body).digest('hex');
  const expected = createHmac('sha256', env.PILOT_WORKER_SECRET)
    .update(['POST', path, time, nonce, digest].join('\n')).digest('base64url');
  if (timingSafeEqual(Buffer.from(signature), Buffer.from(expected))) return headers;
}

function callback(env) {
  const server = createServer({
    pfx: readFileSync(env.PILOT_KEYSTORE), passphrase: env.PILOT_STORE_PASSWORD, minVersion: 'TLSv1.2',
    requestTimeout: 8000, headersTimeout: 5000,
  }, async (req, res) => {
    function reply(status, bytes) {
      if (res.destroyed || res.writableEnded) return;
      res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store' });
      res.end(bytes);
    }
    if (req.method !== 'POST' || req.url !== path) return reply(404);
    if (req.headers['content-encoding'] || req.headers['content-type']?.split(';')[0].trim() !== 'application/json')
      return reply(415);
    if (Number(req.headers['content-length']) > 32768) return reply(413);
    try {
      const chunks = [];
      let size = 0;
      for await (const chunk of req) {
        size += chunk.length;
        if (size > 32768) return reply(413);
        chunks.push(chunk);
      }
      const body = Buffer.concat(chunks);
      const headers = verifiedHeaders(req, body, env);
      if (!headers) return reply(401);
      const upstream = request({ host, port: 18097, path, method: 'POST', agent: false,
        headers: { ...headers, 'content-type': 'application/json', 'content-length': body.length },
      }, response => {
        const parts = [];
        let length = 0;
        response.on('data', chunk => {
          length += chunk.length;
          if (length > 8192) response.destroy(new Error('Oversized receipt'));
          else parts.push(chunk);
        });
        response.on('error', () => reply(502));
        response.on('end', () => {
          if (response.headers['retry-after']) res.setHeader('retry-after', response.headers['retry-after']);
          reply(response.statusCode, Buffer.concat(parts));
        });
      });
      const timer = setTimeout(() => upstream.destroy(new Error('Brain timeout')), 4500);
      upstream.on('error', () => reply(502));
      res.on('close', () => { clearTimeout(timer); upstream.destroy(); });
      upstream.end(body);
    } catch { reply(400); }
  });
  server.maxConnections = 16;
  server.on('error', () => { console.error('Callback listener failed'); process.exitCode = 1; });
  server.listen(19444, host, () => console.log('READY signed callback https://127.0.0.1:19444' + path));
}

try {
  const [command, input] = process.argv.slice(2);
  if (process.argv.length !== 4 || !['prepare', 'serve', 'callback'].includes(command) || !input ||
      /['\r\n]/.test(resolve(input))) throw Error('Usage: node receiver.mjs prepare|serve|callback DIR');
  const dir = resolve(input);
  requirePrivate(dir, true);
  if (command === 'prepare') prepare(dir);
  else if (command === 'serve') await serve(dir, load(dir));
  else callback(load(dir));
} catch (error) {
  console.error('Receiver stopped:', error.code || (error.status ? 'tool exit ' + error.status : error.message));
  process.exitCode = 1;
}
