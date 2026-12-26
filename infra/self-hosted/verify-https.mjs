import {readFileSync} from 'node:fs';
import {setTimeout as sleep} from 'node:timers/promises';
import {pathToFileURL} from 'node:url';
import {fail} from './lib.mjs';

function origins(config) {
  fail(config.mode === 'server' && !config.isolatedLab, 'Only an independent server installation can be checked');
  const urls = [config.apiUrl, config.consoleUrl];
  if (config.profiles?.includes('engage')) urls.push(config.engageUrl);
  for (const address of urls) {
    const url = new URL(address);
    fail(url.protocol === 'https:' && url.origin === address, 'Expected an exact HTTPS origin without credentials');
  }
  fail(new Set(urls).size === urls.length, 'Server origins must be distinct');
  return urls;
}

async function probe(fetcher, url, type) {
  const response = await fetcher(url, {redirect: 'error', cache: 'no-store', signal: AbortSignal.timeout(6000)});
  const mime = response.headers.get('content-type')?.split(';')[0];
  fail(response.status === 200 && !response.redirected, 'Expected HTTP 200 without redirects');
  fail(type === 'js' ? ['text/javascript','application/javascript'].includes(mime) : mime === type,
    'Unexpected response type');
  return type === 'application/json' ? response.json() : response.text();
}

async function web(fetcher, origin, api, engage) {
  const health = await probe(fetcher, origin + '/health', 'application/json');
  fail(health.status === 'UP', 'Web health not ready');
  const html = await probe(fetcher, origin + '/', 'text/html');
  fail(html.includes('runtime-config.js'), 'Missing application entry');
  // Never execute JavaScript returned over the network.
  const js = await probe(fetcher, origin + '/runtime-config.js', 'js');
  const field = engage ? /"platformApiBaseUrl"\s*:\s*"([^"]+)"/g : /\bapiBaseUrl\s*:\s*"([^"]+)"/g;
  const matches = Array.from(js.matchAll(field));
  fail(matches.length === 1 && matches[0][1] === api, 'Web application points to an unexpected API');
}

export async function verifyHttps(config, {fetcher=fetch, pause=sleep, attempts=15}={}) {
  fail(process.env.NODE_TLS_REJECT_UNAUTHORIZED !== '0', 'TLS verification must be enabled');
  const [api, consoleUrl, engage] = origins(config);
  let consecutive = 0, lastFailure = 'not enough consecutive successes';
  for (let attempt = 1; attempt <= attempts; attempt++) {
    let check = 'API';
    try {
      const installation = await probe(fetcher, api + '/api/platform/installation', 'application/json');
      fail(installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL'
        && installation.setupRequired === false, 'Unexpected installation identity');
      check = 'Console';
      await web(fetcher, consoleUrl, api, false);
      if (engage) {
        check = 'Engage';
        await web(fetcher, engage, api, true);
      }
      if (++consecutive === 3) return {https: 'PASSED', attempts: attempt, consecutive, engage: !!engage,
        observedAt: new Date().toISOString(), cloudCutoverQualified: false};
    } catch {
      lastFailure = check;
      consecutive = 0;
    }
    if (attempt < attempts) await pause(2000);
  }
  throw Error('No stable HTTPS readiness. Last failed check: ' + lastFailure);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    fail(process.argv.length === 3, 'Pass a reviewed installation JSON path');
    const config = JSON.parse(readFileSync(process.argv[2], 'utf8'));
    console.log(JSON.stringify(await verifyHttps(config)));
  } catch (e) {
    console.error('HTTPS check failed:', e.message.startsWith('No stable') ? e.message : 'check the server configuration and TLS policy');
    process.exitCode = 1;
  }
}
