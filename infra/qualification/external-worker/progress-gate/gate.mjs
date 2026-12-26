// 010.82 only. The downstream caller and ProdUS still perform their normal authentication.
import { createHash, randomUUID, timingSafeEqual } from 'node:crypto';
import { once } from 'node:events';
import { createServer, request, Server } from 'node:http';
import { setTimeout as delay } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';

const LOCAL = '127.0.0.1';
const HOLD_MS = 6500;
const MAX_BODY = 32768; // ReviewJson.MAX_BODY
const MAX_RESPONSE = 256 * 1024;
const tools = new Set(['start', 'steer', 'status', 'cancel'].map(op => 'produs.review.' + op));
const handshake = new Set(['initialize', 'notifications/initialized', 'ping', 'tools/list']);
const sha = value => createHash('sha256').update(value).digest();
const tag = value => sha(JSON.stringify(value)).toString('hex').slice(0, 24);
const parse = bytes => JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
const id = value => typeof value === 'string' && /^[A-Za-z0-9_][A-Za-z0-9_.:-]{0,127}$/.test(value);
const rpcId = value => Number.isSafeInteger(value) ||
  (typeof value === 'string' && value.length <= 128 && value.trim() && !/[\p{Cc}]/u.test(value));

function pin(config) {
  if (!config || Object.keys(config).length !== 3 || Object.values(config).some(v => typeof v !== 'string') ||
      !/^[0-9a-f]{64}$/.test(config.keySha256) ||
      !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(config.reviewGrantRef) ||
      !/^(?:s|ai)-[0-9a-f]{64}$/.test(config.snapshotRef)) throw new Error('Invalid isolated pilot selection');
  return { ...config, keySha256: Buffer.from(config.keySha256, 'hex') };
}

function select(rpc, pilot) {
  if (rpc?.jsonrpc !== '2.0' || (rpc.method !== 'notifications/initialized' && !rpcId(rpc.id))) return null;
  if (handshake.has(rpc.method)) return { kind: 'handshake' };
  const { name, arguments: args, _meta } = rpc.params ?? {};
  if (rpc.method !== 'tools/call' || !tools.has(name) || args?.version !== 1 ||
      args.reviewGrantRef !== pilot.reviewGrantRef || args.snapshotRef !== pilot.snapshotRef ||
      ![args.runId, args.delegationId, args.commandId].every(id)) return null;
  return { kind: name.slice('produs.review.'.length), args, rpcId: rpc.id, token: _meta?.progressToken };
}

async function read(stream, limit) {
  const chunks = [];
  let size = 0;
  for await (const chunk of stream.iterator({ destroyOnReturn: false })) {
    size += chunk.length;
    if (size > limit) return null;
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}

function forward(port, headers, body, signal) {
  // Construct a fresh request: no client Host, routing, cookies, forwarding or hop-by-hop headers.
  const allowed = { 'content-length': body.length, 'accept-encoding': 'identity' };
  for (const key of ['x-mcp-api-key', 'content-type', 'accept', 'mcp-protocol-version', 'mcp-session-id']) {
    if (headers[key] !== undefined) allowed[key] = headers[key];
  }
  return new Promise((resolve, reject) => {
    const upstream = request({ host: LOCAL, port, path: '/mcp', method: 'POST', agent: false,
      headers: allowed, signal }, resolve);
    upstream.on('error', reject);
    upstream.end(body);
  });
}

// Split the two ProdUS SSE records, not the HTTP chunks. Never reserialize an upstream byte.
async function* records(stream, sse) {
  let pending = Buffer.alloc(0);
  let size = 0;
  for await (const chunk of stream) {
    size += chunk.length;
    if (size > MAX_RESPONSE) throw new Error('Response limit');
    if (!sse) { yield [chunk]; continue; }
    pending = Buffer.concat([pending, chunk]);
    for (;;) {
      const boundary = /\r?\n\r?\n/.exec(pending.toString('latin1'));
      if (!boundary) break;
      const end = boundary.index + boundary[0].length;
      const bytes = pending.subarray(0, end);
      pending = pending.subarray(end);
      let rpc;
      const data = bytes.subarray(0, boundary.index);
      if (data.subarray(0, 5).toString() === 'data:') {
        try { rpc = parse(data.subarray(5)); } catch { /* Not a proof frame; relay unchanged. */ }
      }
      yield [bytes, rpc];
    }
  }
  if (pending.length) yield [pending];
}

function accepted(rpc, call) {
  const receipt = rpc?.result?.structuredContent;
  return rpc?.jsonrpc === '2.0' && rpc.id === call.rpcId && !('error' in rpc) &&
    rpc.result?.isError === false && receipt?.status === 'accepted' &&
    ['version', 'runId', 'delegationId', 'commandId'].every(key => receipt[key] === call.args[key]);
}

// A completed write is a local socket observation, not proof that the worker saw it.
function flush(res, bytes) {
  return new Promise((resolve, reject) => res.write(bytes, err => err ? reject(err) : resolve()));
}

export async function listen(config, { testBackend, wrongTokenCanary = false,
  audit = entry => console.log(JSON.stringify(entry)) } = {}) {
  const pilot = pin(config);
  // Tests can supply only an already bound in-process IPv4 loopback server, never a destination URL.
  const local = testBackend instanceof Server && testBackend.address();
  if (testBackend !== undefined && local?.address !== LOCAL) throw new Error('Invalid test server');
  const port = local ? local.port : 8080;
  let used = false;
  let sequence = 0;
  const server = createServer({ requestTimeout: 10000, headersTimeout: 5000 }, async (req, res) => {
    const started = performance.now();
    const elapsed = () => Math.round(performance.now() - started);
    const stats = { call: ++sequence, frames: 0, progress: 0, matches: 0, finals: 0, canaries: 0 };
    const log = phase => audit({ phase, atMs: Date.now(), elapsedMs: elapsed(), ...stats });
    const abort = new AbortController();
    const signal = AbortSignal.any([abort.signal, AbortSignal.timeout(20000)]);
    res.once('close', () => {
      abort.abort();
      log(res.writableFinished ? 'finished' : 'aborted');
    });
    function reject(code) {
      stats.status = code;
      res.writeHead(code, { connection: 'close', 'cache-control': 'no-store' }).end();
    }
    try {
      if (req.method !== 'POST' || req.url !== '/mcp') return reject(404);
      const headers = req.headers;
      const key = headers['x-mcp-api-key'];
      if (!key || req.headersDistinct['x-mcp-api-key'].length !== 1 ||
          !timingSafeEqual(sha(key), pilot.keySha256)) return reject(403);
      if (headers['content-encoding'] || req.headersDistinct['content-type']?.length !== 1 ||
          !/^application\/json(?:\s*;\s*charset=utf-8)?$/i.test(headers['content-type'])) return reject(415);
      const body = await read(req, MAX_BODY);
      if (!body) return reject(413);
      let call;
      try { call = select(parse(body), pilot); } catch { return reject(400); }
      if (!call) return reject(403);
      stats.kind = call.kind;
      if (call.args) {
        stats.tokenPresent = Boolean(rpcId(call.token));
        stats.run = tag(call.args.runId);
        stats.command = tag(call.args.commandId);
        stats.rpc = tag(call.rpcId);
      }
      const upstream = await forward(port, headers, body, signal);
      stats.status = upstream.statusCode;
      const type = upstream.headers['content-type'];
      if (upstream.headers['content-encoding'] && upstream.headers['content-encoding'] !== 'identity') {
        upstream.destroy();
        return reject(502);
      }
      const sse = stats.status === 200 && /^text\/event-stream(?:;|$)/i.test(type);
      const candidate = sse && call.kind === 'start' && stats.tokenPresent &&
        headers.accept?.split(',').some(item => item.trim().toLowerCase() === 'text/event-stream') &&
        ['2025-06-18', '2025-11-25'].includes(headers['mcp-protocol-version']);
      res.writeHead(stats.status, {
        'cache-control': 'no-store', 'x-accel-buffering': 'no', ...(type && { 'content-type': type })
      });
      for await (const [bytes, rpc] of records(upstream, sse)) {
        if (sse) stats.frames++;
        if (rpc?.jsonrpc === '2.0' && rpc.method === 'notifications/progress') {
          stats.progress++;
          if (stats.tokenPresent && rpc.params?.progressToken === call.token) {
            stats.matches++;
            if (candidate && stats.frames === 1 && !('id' in rpc) && rpc.params.progress === 1 &&
                !('total' in rpc.params) && !('percentage' in rpc.params)) {
              await flush(res, bytes);
              stats.firstMs = elapsed();
              log('progress-flushed');
              continue;
            }
          }
        }
        if (rpc?.jsonrpc === '2.0' && ('result' in rpc || 'error' in rpc)) {
          stats.finals++;
          stats.correlated = call.kind === 'start' && accepted(rpc, call);
          if (!used && stats.firstMs !== undefined && stats.frames === 2 && stats.correlated) {
            used = true;
            stats.finalReceivedMs = elapsed();
            if (wrongTokenCanary) {
              // Different token and a higher raw count: a leaked tick would be observable, not a percentage.
              const params = { progressToken: randomUUID(), progress: 2 };
              await flush(res, 'data: ' + JSON.stringify({ jsonrpc: '2.0', method: 'notifications/progress', params }) + '\n\n');
              stats.canaries++;
            }
            log('holding');
            await delay(HOLD_MS, undefined, { signal });
            await flush(res, bytes);
            stats.releasedMs = elapsed();
            stats.holdMs = stats.releasedMs - stats.finalReceivedMs;
            log('released');
            continue;
          }
        }
        res.write(bytes);
      }
      res.end();
    } catch {
      if (res.headersSent) res.destroy();
      else if (!res.destroyed) reject(502);
    }
  });
  server.maxConnections = 16;
  server.on('clientError', (_error, socket) => socket.destroy());
  server.listen(local ? 0 : 18082, LOCAL);
  await once(server, 'listening');
  return server;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [mode, option, ...extra] = process.argv.slice(2);
  if (mode !== '--isolated-01082' || extra.length || (option !== undefined && option !== '--wrong-token-canary')) {
    console.error('Not started. See README.md for isolated pilot mode.');
    process.exitCode = 2;
  } else {
    try {
      const config = parse(await read(process.stdin, 1024));
      await listen(config, { wrongTokenCanary: option === '--wrong-token-canary' });
    } catch {
      console.error('Cannot start isolated progress gate.');
      process.exitCode = 1;
    }
  }
}
