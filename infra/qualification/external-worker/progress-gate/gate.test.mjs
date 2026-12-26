import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { randomUUID, createHash } from 'node:crypto';
import { once } from 'node:events';
import { createServer, request } from 'node:http';
import { test } from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { listen } from './gate.mjs';

const host = '127.0.0.1';
const key = randomUUID(); // Disposable stand-in, never read from the environment.
const pilot = { keySha256: createHash('sha256').update(key).digest('hex'),
  reviewGrantRef: randomUUID(), snapshotRef: 's-' + 'b'.repeat(64) };
const token = randomUUID();
const args = { version: 1, runId: randomUUID(), delegationId: randomUUID(), commandId: randomUUID(),
  reviewGrantRef: pilot.reviewGrantRef, snapshotRef: pilot.snapshotRef, deadline: '2030-01-01T00:00:00Z',
  instruction: 'private synthetic instruction', evidenceScope: ['e-' + 'a'.repeat(32)] };
const start = { jsonrpc: '2.0', id: 'private-rpc-id', method: 'tools/call',
  params: { name: 'produs.review.start', arguments: args, _meta: { progressToken: token } } };
const receipt = { version: 1, runId: args.runId, delegationId: args.delegationId, commandId: args.commandId,
  status: 'accepted', jobId: randomUUID(), jobRevision: 1 };
const frame = obj => 'data: ' + JSON.stringify({ jsonrpc: '2.0', ...obj }) + '\n\n';
const progress = (progressToken = token) => frame({ method: 'notifications/progress',
  params: { progress: 1, progressToken, message: 'private \u2603' } });
const result = (patch = {}, id = start.id) => frame({ id, result: {
  isError: false, structuredContent: { ...receipt, ...patch }, content: [{ type: 'text', text: 'private receipt' }]
} });
const headers = { 'content-type': 'application/json', accept: 'application/json, text/event-stream',
  'mcp-protocol-version': '2025-11-25', 'x-mcp-api-key': key };
const sse = { 'content-type': 'text/event-stream;charset=UTF-8' };

async function fixture(t, respond, wrongTokenCanary = false) {
  const audit = [], hits = [];
  const backend = createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    hits.push({ method: req.method, url: req.url, headers: req.headers, body: Buffer.concat(chunks).toString() });
    respond(res, hits.length);
  });
  backend.listen(0, host);
  await once(backend, 'listening');
  const gate = await listen(pilot, { testBackend: backend, audit: e => audit.push(e), wrongTokenCanary });
  t.after(() => {
    for (const server of [gate, backend]) { server.close(); server.closeAllConnections(); }
    const logs = JSON.stringify(audit);
    for (const value of [key, pilot.keySha256, token, pilot.reviewGrantRef, pilot.snapshotRef, args.runId,
      args.delegationId, args.commandId, receipt.jobId, args.evidenceScope[0], 'private']) {
      assert.ok(!logs.includes(value), 'sensitive content in audit');
    }
  });
  function send(body = start, options = {}) {
    const client = request({ host, port: gate.address().port, method: 'POST', path: '/mcp', headers,
      agent: false, ...options });
    const response = once(client, 'response').then(([res]) => res);
    client.end(typeof body === 'string' ? body : JSON.stringify(body));
    return response;
  }
  return { send, audit, hits };
}

async function read(res) {
  const chunks = [];
  for await (const chunk of res) chunks.push(chunk);
  return Buffer.concat(chunks).toString();
}

test('inert by default; no destination flag, arbitrary test URL or unpinned configuration', async () => {
  const file = fileURLToPath(new URL('gate.mjs', import.meta.url));
  for (const args of [[], ['--wrong-token-canary'], ['--isolated-01082', '--url=http://example.invalid']]) {
    const run = spawnSync(process.execPath, [file, ...args], { env: {}, timeout: 2000 });
    assert.equal(run.status, 2);
    assert.equal(run.stdout.length, 0);
  }
  await assert.rejects(listen({ ...pilot, upstream: 'http://example.invalid' }));
  await assert.rejects(listen({ ...pilot, reviewGrantRef: '*' }));
  await assert.rejects(listen({ ...pilot, snapshotRef: 'ai-*' }));
  const isolated = await listen({ ...pilot, snapshotRef: 'ai-' + 'c'.repeat(64) });
  await new Promise(resolve => isolated.close(resolve));
  await assert.rejects(listen(pilot, { testBackend: 'http://example.invalid' }));
});

test('rejects out-of-scope traffic locally', async t => {
  const { send, hits } = await fixture(t, res => res.end());
  const change = patch => ({ ...start, params: { ...start.params, ...patch } });
  for (const [body, options, status] of [
    [start, { method: 'PUT' }, 404], [start, { path: '/mcp?x=1' }, 404], [start, { path: '/mcp/' }, 404],
    [start, { path: 'http://example.invalid/mcp' }, 404],
    [start, { headers: {} }, 403], [start, { headers: { ...headers, 'x-mcp-api-key': 'wrong' } }, 403],
    [start, { headers: { ...headers, 'x-mcp-api-key': [key, key] } }, 403],
    [start, { headers: { ...headers, 'content-type': 'text/plain' } }, 415],
    ['x'.repeat(32769), {}, 413], ['{', {}, 400], [[start], {}, 403],
    [change({ name: 'produs.review.start.extra' }), {}, 403],
    [change({ arguments: { ...args, reviewGrantRef: randomUUID() } }), {}, 403],
    [change({ arguments: { ...args, snapshotRef: 's-' + 'c'.repeat(64) } }), {}, 403],
    [{ ...start, method: 'resources/read' }, {}, 403],
  ]) {
    const response = await send(body, options);
    assert.equal(response.statusCode, status);
    assert.equal(await read(response), '');
  }
  assert.equal(hits.length, 0);
});

test('forwards only the MCP headers and exact bytes; no replay, redirect or invented success', async t => {
  const { send, hits } = await fixture(t, (res, n) => {
    if (n === 1) res.writeHead(202).end();
    if (n === 2) res.writeHead(401).end('denied');
    if (n === 3) res.writeHead(307, { location: 'http://example.invalid/' }).end();
    if (n === 4) res.destroy();
  });
  const body = '{ "jsonrpc": "2.0", "method": "notifications/initialized" }';
  const res = await send(body, { headers: { ...headers, host: 'example.invalid', 'x-forwarded-host': 'private',
    authorization: 'private', cookie: 'private' } });
  assert.equal(res.statusCode, 202);
  assert.equal(await read(res), '');
  assert.equal(hits[0].method, 'POST');
  assert.equal(hits[0].url, '/mcp');
  assert.equal(hits[0].body, body);
  for (const [k, v] of Object.entries(headers)) assert.ok(hits[0].headers[k] === v);
  assert.match(hits[0].headers.host, /^127\.0\.0\.1:\d+$/);
  for (const k of ['authorization', 'cookie', 'x-forwarded-host']) assert.equal(hits[0].headers[k], undefined);
  const denied = await send(start);
  assert.equal(denied.statusCode, 401);
  assert.equal(await read(denied), 'denied');
  const redirect = await send({ jsonrpc: '2.0', id: 2, method: 'initialize' });
  assert.equal(redirect.statusCode, 307);
  assert.equal(redirect.headers.location, undefined);
  await read(redirect);
  const failed = await send({ jsonrpc: '2.0', id: 3, method: 'tools/list' });
  assert.equal(failed.statusCode, 502);
  assert.equal(await read(failed), '');
  assert.equal(hits.length, 4);
});

test('no hold or canary on missing/wrong token, foreign final, rejection, other tools or JSON', { timeout: 3000 }, async t => {
  const cases = [
    [start, progress('foreign') + result()],
    [start, progress() + result({}, 'foreign')],
    ...['runId', 'delegationId', 'commandId', 'status'].map(k => [start, progress() + result({ [k]: 'foreign' })]),
    [start, progress() + frame({ id: start.id, error: { code: -1 } })],
    [start, progress() + result(), sse, { ...headers, 'mcp-protocol-version': '2024-11-05' }],
    [start, progress() + result(), sse, { ...headers, accept: 'application/json' }],
    [start, result()], [start, 'data: malformed\n\n' + result()],
    [{ ...start, params: { ...start.params, _meta: {} } }, progress() + result()],
    ...['steer', 'cancel', 'status'].map(op => [
      { ...start, params: { ...start.params, name: 'produs.review.' + op } }, progress() + result()]),
    [start, '{"jsonrpc":"2.0","id":"private-rpc-id","result":{}}', { 'content-type': 'application/json' }]
  ];
  const { send, audit } = await fixture(t, (res, n) => res.writeHead(200, cases[n - 1][2] ?? sse).end(cases[n - 1][1]), true);
  for (const [call, bytes, , requestHeaders = headers] of cases)
    assert.equal(await read(await send(call, { headers: requestHeaders })), bytes);
  assert.equal(audit.filter(e => e.phase === 'holding' || e.canaries).length, 0);
  assert.equal(audit[0].matches, 0);
});

test('client abort cancels a pending hold without releasing or repeating the command', async t => {
  const { send, hits, audit } = await fixture(t, res => res.writeHead(200, sse).end(progress() + result()));
  const res = await send();
  res.destroy();
  for (let i = 0; i < 50 && audit.at(-1)?.phase !== 'aborted'; i++) await delay(10);
  assert.deepEqual(audit.map(e => e.phase), ['progress-flushed', 'holding', 'aborted']);
  assert.equal(hits.length, 1);
});

test('real-time split and coalesced SSE windows', { timeout: 11000, concurrency: true }, async t => {
  await Promise.all([false, true].map(canary => t.test(canary ? 'isolated negative control' : 'unaltered bytes', async t => {
    const tick = canary ? progress() : progress().replaceAll('\n', '\r\n');
    const final = result();
    let finishUpstream;
    const { send, audit, hits } = await fixture(t, (res, n) => {
      res.writeHead(200, sse);
      if (canary || n !== 1) return res.end(tick + final);
      const bytes = Buffer.from(tick);
      const split = bytes.indexOf(0xe2) + 1;
      res.write(bytes.subarray(0, split));
      setTimeout(() => res.write(bytes.subarray(split, -1)), 15);
      setTimeout(() => res.write(bytes.subarray(-1)), 30);
      finishUpstream = () => res.end(final);
    }, canary);
    const before = performance.now();
    const res = await send();
    assert.equal(res.headers['x-accel-buffering'], 'no');
    assert.equal(res.headers['content-length'], undefined);
    let wire = '';
    res.setEncoding('utf8');
    res.on('data', chunk => { wire += chunk; });
    const ended = once(res, 'end');
    await once(res, 'data');
    assert.ok(performance.now() - before < 1500);
    assert.ok(wire.startsWith(tick));
    // In the split case the upstream hasn't even sent the receipt when the client sees progress.
    if (!canary) finishUpstream();
    await delay(5000);
    assert.equal(res.complete, false);
    assert.equal(audit.at(-1).phase, 'holding');
    assert.ok(!wire.includes(receipt.jobId));
    const pending = wire.split(/\r?\n\r?\n/).filter(Boolean).map(v => JSON.parse(v.slice(5)).params);
    assert.equal(pending.length, canary ? 2 : 1);
    if (canary) {
      assert.notEqual(pending[1].progressToken, token);
      assert.equal(pending[1].progress, 2);
    }
    // Test-side observer only; this does not execute the Java gateway.
    const seen = pending.filter(e => e.progressToken === token);
    assert.deepEqual(seen.map(e => e.progress), [1]);
    assert.ok(pending.every(e => !('total' in e) && !('percentage' in e)));
    const early = wire;
    await ended;
    assert.equal(wire, early + final);
    if (!canary) assert.equal(wire, tick + final);
    assert.equal(hits.length, 1);
    const released = audit.find(e => e.phase === 'released');
    assert.equal(released.matches, 1);
    assert.equal(released.progress, 1);
    assert.equal(released.finals, 1);
    assert.equal(released.canaries, Number(canary));
    assert.equal(released.correlated, true);
    assert.ok(released.holdMs >= 6450 && released.holdMs < 8000);
    assert.ok(released.firstMs <= released.finalReceivedMs);
    assert.equal(released.frames, 2);
    assert.equal(released.run, audit[0].run);
    assert.match(released.command, /^[a-f0-9]{24}$/);
    t.diagnostic('first=' + released.firstMs + 'ms hold=' + released.holdMs + 'ms canaries=' + released.canaries);
    assert.equal(await read(await send()), tick + final);
    assert.equal(audit.filter(e => e.phase === 'holding').length, 1);
  })));
});
