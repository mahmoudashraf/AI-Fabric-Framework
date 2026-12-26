// Private pilot relay. Only the Mac holds the provider key. Each admitted call
// permanently consumes a conservative reservation even if the connection drops.
import { readFileSync, appendFileSync, existsSync, openSync, closeSync, unlinkSync } from 'node:fs';
import { parseEnv } from 'node:util';
import { createServer } from 'node:http';
import { createServer as createTlsServer } from 'node:https';
import { resolve } from 'node:path';
import { timingSafeEqual } from 'node:crypto';

const [work, envPath, name, port] = process.argv.slice(2);
if (!['vega', 'produs'].includes(name) || !/^\d{4,5}$/.test(port)) throw Error('Invalid pilot');
const provider = parseEnv(readFileSync(envPath, 'utf8')).OPENAI_API_KEY;
if (!provider?.startsWith('sk-')) throw Error('Test provider key not configured');
const token = Buffer.from('Bearer ' + readFileSync(resolve(work, name + '.token'), 'utf8').trim());
if (token.length < 39) throw Error('Missing relay key');
const journal = resolve(work, name + '.meter');
const lock = journal + '.lock';
closeSync(openSync(lock, 'wx', 0o600));
process.on('exit', () => unlinkSync(lock));
const previous = existsSync(journal) ? readFileSync(journal,'utf8').split('\n').filter(v => v.startsWith('reserve ')) : [];
let count = previous.length;
let reserved = previous.reduce((sum,line) => sum + Number(line.split(' ')[2]),0);
if (!Number.isSafeInteger(reserved) || reserved < count * 40000) throw Error('Invalid reservations');
function log(text) {
  appendFileSync(journal, text + '\n', {mode:0o600});
  console.log(text);
}
const handle = async (req, res) => {
  const error = status => { res.writeHead(status, {'Content-Type':'application/json'}); res.end('{"error":{"message":"pilot unavailable"}}'); };
  try {
    if (req.url !== '/v1/chat/completions' || req.method !== 'POST') return error(404);
    const auth = Buffer.from(req.headers.authorization ?? '');
    if (auth.length !== token.length || !timingSafeEqual(auth,token)) return error(401);
    let bytes = 0;
    const chunks = [];
    for await (const chunk of req) {
      bytes += chunk.length;
      if (bytes > 600000) return error(413);
      chunks.push(chunk);
    }
    const body = JSON.parse(Buffer.concat(chunks).toString());
    const comparison = body.model === 'gpt-5.4-mini';
    if ((!comparison && body.model !== 'gpt-4o-mini') || body.stream || (body.n ?? 1) !== 1 ||
        body.tools || body.audio || body.modalities || body.web_search_options ||
        !Array.isArray(body.messages) || !body.messages.every(m => typeof m.content === 'string' ||
          (Array.isArray(m.content) && m.content.every(c=>c.type === 'text'))) ||
        !['auto','default'].includes(body.service_tier ?? 'auto')) {
      console.log('REJECT model, feature or unsupported message shape', Object.keys(body).join(','));
      return error(400);
    }
    // 128k input at $0.15/M + 16,384 output at $0.60/M < $0.03.
    // Mini comparison: <50k text tokens at $0.75/M + 4096 at $4.50/M.
    // Never refund an attempt, even on timeout. Keep this rerun within $5.40 + $3.60.
    if (comparison) {
      if (bytes > 46000 || body.messages.length > 32) return error(413);
      const cap = body.max_completion_tokens ?? body.max_tokens ?? 4096;
      if (!Number.isInteger(cap) || cap < 1) return error(400);
      body.max_completion_tokens = Math.min(4096, cap);
      body.reasoning_effort = 'none';
      delete body.max_tokens;
      delete body.temperature;
      delete body.top_p;
    }
    const charge = comparison ? 60000 : 40000;
    if (reserved + charge > (name === 'vega' ? 5400000 : 3600000)) return error(429);
    reserved += charge;
    const index = ++count;
    log('reserve ' + index + ' ' + charge + ' ' + body.model);
    const response = await fetch('https://api.openai.com/v1/chat/completions', {
      method:'POST', headers:{Authorization:'Bearer '+provider,'content-type':'application/json'},
      redirect:'error', signal:AbortSignal.timeout(45000),
      body:JSON.stringify({...body,store:false,service_tier:'default'})
    });
    const data = await response.json();
    const usage = data?.usage;
    if (!response.ok || !usage) {
      log('unconfirmed ' + index + ' ' + response.status);
      return error(502);
    }
    log('settled ' + index + ' ' + usage.prompt_tokens + ' ' + usage.completion_tokens);
    if (process.env.PILOT_SYNTHETIC_TRACE === '1') {
      appendFileSync(journal + '.trace', JSON.stringify({index, messages:body.messages,
        decision:data.choices?.[0]?.message?.content}) + '\n', {mode:0o600});
    }
    res.writeHead(200, {'Content-Type':'application/json'});
    res.end(JSON.stringify(data));
  } catch { if (!res.headersSent) error(502); }
};
// Only the synthetic, networkless test JVM trusts this disposable endpoint.
// Upstream uses the Mac's normal TLS trust and never sees a test certificate.
const server = name === 'produs' ? createTlsServer({
  pfx: readFileSync(resolve(work, 'meter.p12')),
  passphrase: readFileSync(resolve(work, 'pilot-trust.pass'),'utf8').trim()
}, handle) : createServer(handle);
server.listen(Number(port),'127.0.0.1',()=>console.log('Listening for '+name));
for (const signal of ['SIGINT','SIGTERM']) process.once(signal,()=>process.exit(0));
setTimeout(()=>process.exit(0),3600000).unref();
