// Recovery workstation: authenticated by the operator's pinned staging SSH and offline vault.
import { build } from 'esbuild'
import { chromium } from 'playwright'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { createServer } from 'node:http'
import { fileURLToPath } from 'node:url'
import { spawn } from 'node:child_process'
import { run, ssh } from '../../../infra/platform-database/tools/staging-vault.mjs'

const mode = process.argv[2]
assert(['--review','--verify','--status','--interactive'].includes(mode))
const here = file => fileURLToPath(new URL(file, import.meta.url))
const scope = { deploymentId: 'dep-a9d6d646', targetProfileId: 'dtp-onehome-staging' }
const command = 'sudo -n python3 -IB /etc/loomai/staging-candidate/control-1083/tools/rebuild-console.py'
const token = randomBytes(32).toString('hex')

function rpc(action, operationId) {
  assert(['preview','status','start'].includes(action))
  assert(action !== 'start' || (mode !== '--review' && /^[a-f0-9]{32}$/.test(operationId)))
  return new Promise((resolve,reject) => {
    const child = spawn('ssh',[...ssh(),command],{timeout: 30000, stdio:['pipe','pipe','ignore']})
    let body = ''
    child.stdout.on('data', bytes => {body += bytes})
    child.once('error',reject)
    child.stdin.on('error',reject)
    child.once('close',code => {
      try {
        assert.equal(code,0)
        resolve(JSON.parse(body))
      } catch { reject(Error('Staging recovery request failed')) }
    })
    child.stdin.end(JSON.stringify({...scope,action,operationId}))
  })
}

if (mode === '--status') {
  const job = await rpc('status')
  console.log([job.phase || 'idle', job.indexed, job.failedAt, job.reason].filter(v => v != null).join(' '))
  process.exit(0)
}
run(process.execPath,[here('../../../infra/platform-database/tools/staging-vault.mjs'),'check-root'])
const js = (await build({entryPoints:[here('./recoveryConsole.tsx')],write:false,bundle:true,minify:true,
  jsx:'automatic', define:{'process.env.NODE_ENV':'"production"'}})).outputFiles[0].contents
const html = '<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>LoomAI Console | Recovery</title><div id="root"></div><script src="/console.js"></script></html>'
let origin
const server = createServer(async (req,res) => {
  res.setHeader('Cache-Control','no-store')
  res.setHeader('Referrer-Policy','no-referrer')
  res.setHeader('Content-Security-Policy',"default-src 'none'; script-src 'self'; connect-src 'self'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'")
  if (origin !== 'http://'+req.headers.host) return res.writeHead(403).end()
  if (req.method === 'GET' && req.url === '/') return res.writeHead(200,{'Content-Type':'text/html'}).end(html)
  if (req.method === 'GET' && req.url === '/console.js') return res.writeHead(200,{'Content-Type':'application/javascript'}).end(js)
  if (req.method !== 'POST' || req.url !== '/recovery' || req.headers.origin !== origin ||
      req.headers.authorization !== 'Bearer '+token || req.headers['content-type'] !== 'application/json' ||
      !(Number(req.headers['content-length']) <= 256)) return res.writeHead(403).end()
  try {
    let payload=''
    for await (const chunk of req) payload+=chunk
    const {action,operationId} = JSON.parse(payload)
    const reply = await rpc(action,operationId)
    if (action==='status') console.log(reply.phase, reply.indexed)
    res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify(reply))
  } catch { res.writeHead(409).end() }
})
await new Promise(resolve => server.listen(0,'127.0.0.1',resolve))
origin='http://127.0.0.1:'+server.address().port
let browser
try {
  assert.equal((await fetch(origin+'/recovery',{method:'POST'})).status,403)
  browser=await chromium.launch({headless:mode!=='--interactive'})
  const page = await browser.newPage()
  await page.addInitScript(secret => sessionStorage.setItem('operator', secret), token)
  await page.goto(origin)
  await page.getByRole('button',{name:'Rebuild Smart Brain'}).click()
  await page.getByText('13 approved documents to reindex').waitFor({timeout:40000})
  const submit=page.getByRole('button',{name:'Start test rebuild'})
  assert(await submit.isDisabled())
  assert(await page.getByText('staging / v18 / Last verified release').isVisible())
  console.log('Private review passed; explicit confirmation required')
  if (mode==='--interactive') {
    await page.waitForEvent('close',{timeout:900000})
  } else if (mode==='--review') {
    await page.getByText('13 approved documents to reindex').click()
    assert(await page.getByText('06-engage-custom-domains.txt').isVisible())
    for (const width of [1280,390]) {
      await page.setViewportSize({width,height:800})
      const dialog=page.getByRole('dialog')
      assert(await dialog.evaluate(el => el.getBoundingClientRect().width <= innerWidth &&
        [...el.querySelectorAll('button,li')].every(item => item.scrollWidth <= item.clientWidth + 1)))
    }
    console.log('Document list and controls fit desktop and phone widths')
  } else if (mode==='--verify') {
    await page.getByRole('checkbox').check()
    await submit.click()
    await page.getByRole('status').waitFor({timeout:30000})
    await page.getByRole('button',{name:'Close'}).click()
    await page.getByRole('button',{name:'View rebuild progress'}).click()
    await page.getByText(/Rebuild verified|Rebuild stopped|Review required/).waitFor({timeout:480000})
    assert(await page.getByText('Rebuild verified').isVisible())
    assert(await page.getByText('13 of 13 documents indexed').isVisible())
    assert(await page.getByText(/The answer cited 06-engage-custom-domains.txt/).isVisible())
    console.log('Console verified indexing, access, cited answer and cleanup')
  }
} finally {
  await browser?.close()
  server.close()
}
