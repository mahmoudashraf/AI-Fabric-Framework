import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {createHash, randomUUID} from 'node:crypto';
import {existsSync, lstatSync, mkdirSync, readFileSync, renameSync, writeFileSync} from 'node:fs';
import path from 'node:path';
import {parseEnv} from 'node:util';

export function privateJson(file) {
  const entry = lstatSync(file);
  assert.ok(entry.isFile() && !entry.isSymbolicLink() && !(entry.mode & 0o077), 'Private regular input file required');
  return JSON.parse(readFileSync(file, 'utf8'));
}
export function privateWrite(dir, name, value) {
  assert.equal(path.basename(name), name, 'Receipt name must not escape its directory');
  mkdirSync(dir, {recursive: true, mode: 0o700});
  const entry = lstatSync(dir);
  assert.ok(entry.isDirectory() && !entry.isSymbolicLink() && !(entry.mode & 0o077), 'Private receipt directory required');
  const temporary = path.join(dir, `.${name}.${randomUUID()}.tmp`);
  writeFileSync(temporary, JSON.stringify(value, null, 2) + '\n', {mode: 0o600, flag: 'wx'});
  renameSync(temporary, path.join(dir, name));
}
export function readEnv(file) {
  const entry = lstatSync(file);
  assert.ok(entry.isFile() && !entry.isSymbolicLink() && !(entry.mode & 0o077), 'Private credential environment file required');
  return parseEnv(readFileSync(file, 'utf8'));
}
export const digest = value => createHash('sha256').update(JSON.stringify(value)).digest('hex');

export function loadFixture(state) {
  const first = path.join(state, 'first-admin.private.json');
  const receipt = path.join(state, 'bootstrap-response.private.json');
  if (existsSync(first) && existsSync(receipt)) return {credentials: privateJson(first), bootstrap: privateJson(receipt)};
  const identity = privateJson(path.join(state, 'outer-identity.json'));
  const container = `${identity.project}-server-1`;
  const docker = args => execFileSync('docker', ['--context', 'desktop-linux', ...args],
    {encoding: 'utf8', maxBuffer: 2 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe']});
  const observed = JSON.parse(docker(['inspect', container]))[0];
  assert.equal(observed.Config.Labels['loomai.installation'], identity.installationId, 'Outer server ownership changed');
  const inside = file => JSON.parse(docker(['exec', container, 'cat', `/var/lib/loomai-install/state/${file}`]));
  return {credentials: inside('first-admin.private.json'), bootstrap: inside('bootstrap-response.private.json')};
}

export class Api {
  constructor(base, {receiptDir, redactValues = []} = {}) {
    const origin = new URL(base);
    assert.ok(['http:', 'https:'].includes(origin.protocol) && ['127.0.0.1', 'localhost', '[::1]'].includes(origin.hostname)
      && origin.port && !origin.username && !origin.password && !origin.search && !origin.hash && origin.pathname === '/', 'Local API origin required');
    this.base = origin.origin; this.receiptDir = receiptDir; this.redactValues = [...redactValues].filter(Boolean);
    this.sequence = 0; this.cookie = '';
  }
  sanitize(value) {
    if (typeof value === 'string') return this.redactValues.reduce((text, secret) => text.split(secret).join('[REDACTED]'), value);
    if (Array.isArray(value)) return value.map(item => this.sanitize(item));
    if (value && typeof value === 'object') return Object.fromEntries(Object.entries(value).map(([key, item]) =>
      [key, /^(password|secretValue|accessToken|refreshToken|apiKey|authorization|cookie)$/i.test(key) ? '[REDACTED]' : this.sanitize(item)]));
    return value;
  }
  async request(resource, {method = 'GET', body, headers = {}, expected, timeoutMs = 60000} = {}) {
    assert.ok(resource.startsWith('/api/') && !resource.startsWith('//') && !resource.includes('#'), 'Relative Platform API path required');
    const url = new URL(resource, this.base);
    assert.equal(url.origin, this.base);
    let response;
    try {
      response = await fetch(url, {method, redirect: 'error', signal: AbortSignal.timeout(timeoutMs),
        headers: {Accept: 'application/json', ...(body === undefined ? {} : {'Content-Type': 'application/json'}),
          ...(this.cookie ? {Cookie: this.cookie} : {}), ...headers},
        ...(body === undefined ? {} : {body: JSON.stringify(body)})});
    } catch {
      throw Error(`Local transport incomplete for ${method} ${resource}; no write was retried`);
    }
    const text = await response.text();
    assert.ok(Buffer.byteLength(text) < 4 * 1024 * 1024, 'Oversized API response');
    let value; try { value = text ? JSON.parse(text) : null; } catch { value = text; }
    if (this.receiptDir) privateWrite(this.receiptDir, `${String(++this.sequence).padStart(4, '0')}-${method.toLowerCase()}-${randomUUID().slice(0, 8)}.private.json`,
      this.sanitize({at: new Date().toISOString(), method, resource, status: response.status, value}));
    const allowed = expected === undefined ? response.ok : (Array.isArray(expected) ? expected : [expected]).includes(response.status);
    if (!allowed) throw Error(`${method} ${resource} returned ${response.status}; response retained privately`);
    return {value, response};
  }
  async login(email, password, expectedRole) {
    this.redactValues.push(password);
    const {value, response} = await this.request('/api/platform/auth/login', {method: 'POST', body: {email, password}});
    assert.equal(value.authenticated, true); if (expectedRole) assert.equal(value.role, expectedRole);
    const cookies = response.headers.getSetCookie();
    assert.equal(cookies.length, 1, 'Expected one normal session cookie');
    assert.match(cookies[0], /HttpOnly/i);
    this.cookie = cookies[0].split(';')[0]; this.redactValues.push(this.cookie);
    return value;
  }
  async logout() {
    if (!this.cookie) return;
    await this.request('/api/platform/auth/logout', {method: 'POST'});
    this.cookie = '';
    const {value} = await this.request('/api/platform/auth/session');
    assert.equal(value.authenticated, false, 'Own session did not log out normally');
  }
}

export async function poll(read, accept, {timeoutMs = 600000, intervalMs = 2000, label = 'local operation'} = {}) {
  const deadline = Date.now() + timeoutMs;
  do {
    const value = await read();
    if (accept(value)) return value;
    await new Promise(resolve => setTimeout(resolve, intervalMs));
  } while (Date.now() < deadline);
  throw Error(`Timed out waiting for ${label}; no mutation was repeated`);
}

export class Checkpoints {
  constructor(dir, name) {
    this.dir = dir; this.name = name;
    const file = path.join(dir, name);
    this.value = existsSync(file) ? privateJson(file) : {runId: randomUUID(), startedAt: new Date().toISOString(), steps: {}};
  }
  save() { privateWrite(this.dir, this.name, this.value); }
  async once(name, command, execute) {
    const fingerprint = digest(command), prior = this.value.steps[name];
    if (prior) {
      assert.equal(prior.fingerprint, fingerprint, `Checkpoint ${name} input changed`);
      assert.equal(prior.state, 'CONFIRMED', `Checkpoint ${name} has an uncertain outcome; inspect real state before any replay`);
      return prior.result;
    }
    this.value.steps[name] = {state: 'PENDING', fingerprint, startedAt: new Date().toISOString()}; this.save();
    const result = await execute();
    this.value.steps[name] = {state: 'CONFIRMED', fingerprint, confirmedAt: new Date().toISOString(), result}; this.save();
    return result;
  }
}
