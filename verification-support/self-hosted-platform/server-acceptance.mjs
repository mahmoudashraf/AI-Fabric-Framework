import assert from 'node:assert/strict';
import path from 'node:path';
import {chromium} from '../../Platfrom/ui/node_modules/playwright/index.mjs';
import {verifyHttps} from '../../infra/self-hosted/verify-https.mjs';
import {privateJson, loadFixture, privateWrite} from './journey-api.mjs';

// The optional monitoring check also signs in as the installation administrator.
const [dir, suffix, monitoring] = process.argv.slice(2);
assert.ok(!monitoring || monitoring === '--monitoring');
const fleet = '/api/admin/infrastructure/monitoring/servers';
assert.ok(path.isAbsolute(dir) && /^[a-z0-9.-]+$/.test(suffix));
const config = privateJson(path.join(dir, 'install.json'));
const api = 'https://api.' + suffix, ui = 'https://console.' + suffix;
assert.ok(config.apiUrl === api && config.consoleUrl === ui && config.engageUrl === 'https://apps.' + suffix);
const {credentials} = loadFixture(dir);
assert.equal(credentials.ownerEmail,config.ownerEmail);
const documentRun = privateJson(path.join(dir, 'brain-journey/checkpoints.private.json'));
const assistant = privateJson(path.join(dir, 'assistant-journey/assistant-checkpoints.private.json'));
const {boundedVerified: quick, autonomousVerified: auto} = assistant;
const brain = quick.receipt.resourceId;
assert.ok(quick.sessionId === auto.sessionId && brain === auto.receipt.resourceId);
const release = documentRun.verifiedRelease, original = documentRun.activeDocument.source;
assert.equal(release.targetProfileId, 'dtp-self-hosted-staging');
const sourcePath = '/api/deployments/' + encodeURIComponent(release.deploymentId) + '/targets/' + release.targetProfileId
  + '/releases/' + encodeURIComponent(release.id) + '/document-knowledge/sources/' + encodeURIComponent(original.sourceId);
const historyPath = '/api/configuration-assistant/sessions/' + encodeURIComponent(quick.sessionId);
const internalPath = '/api/deployments/loomai-configuration-assistant/draft';
const result = {core: await verifyHttps(config), cloudSwitch: 'HOLD', modelCallsRequested: false};
const browser = await chromium.launch({headless:true});
const ctx = await browser.newContext({serviceWorkers:'block', reducedMotion:'reduce',viewport:{width:1280,height:900}});
const writes = new Set(['/api/platform/auth/login','/api/platform/auth/logout','/api/configuration-assistant/sessions','/api/platform/preferences']);
const denied = async url => {
  const r = await ctx.request.get(api + url,{maxRedirects:0});
  assert.ok([401,403,404].includes(r.status()), 'Expected protected endpoint to deny access: ' + r.status());
  return r.status();
};
async function get(url) {
  const r = await ctx.request.get(api+url,{maxRedirects:0});
  assert.equal(r.status(),200,'Expected HTTP 200 for ' + url);
  return r.json();
}
let loggedIn = false;
try {
  const problems = [];
  await ctx.route('**/*', async route=>{
    const req=route.request(), url=new URL(req.url());
    if (![api,ui].includes(url.origin) || (!['GET','HEAD','OPTIONS'].includes(req.method()) &&
        (url.origin !== api || !writes.has(url.pathname)))) {
      problems.push('Unexpected origin or write: '+url.pathname);
      return route.abort();
    }
    return route.continue();
  });
  const page = await ctx.newPage();
  page.setDefaultTimeout(20000);
  page.on('pageerror',e=>problems.push(e.name));
  result.beforeLogin = [await denied(sourcePath), await denied(historyPath)];
  await page.goto(ui+'/sign-in');
  await page.getByRole('textbox',{name:/^Email/}).fill(credentials.ownerEmail);
  await page.getByLabel(/^Password/).fill(credentials.ownerPassword);
  await page.getByRole('button',{name:'Sign in',exact:true}).click();
  await page.waitForURL(url=>url.origin===ui && url.pathname!=='/sign-in');
  loggedIn = true;
  const status = await get('/api/configuration-assistant/status');
  assert.ok(status.ready && status.autonomousEnabled && status.engine==='CONFIGURED_BRAIN');
  result.deniedUpdates=await denied('/api/self-hosted/updates');
  assert.equal(result.deniedUpdates,403);
  if (monitoring) assert.equal(await denied(fleet),403);
  result.deniedInternalDraft=await denied(internalPath);
  const active = (await get(sourcePath)).source;
  for(const field of ['sourceId','activeVersion','datasetId','providerRevisionFingerprint','objectLocatorDigest'])
    assert.ok(original[field] != null && active[field]===original[field], 'Indexed source changed: '+field);
  assert.equal(active.status,'ACTIVE');
  const releases=await get('/api/deployments/'+encodeURIComponent(release.deploymentId)+'/releases');
  assert.ok(releases.some(row=>row.id===release.id && row.status==='APPLIED_VERIFIED' && row.verificationStatus==='PASSED'));
  result.indexedVersion=active.activeVersion;
  const history=await get(historyPath);
  assert.ok([quick,auto].every(item=>history.turns.some(t=>t.id===item.turnId && t.status==='SAVED')));
  assert.equal((await get('/api/deployments/'+encodeURIComponent(brain)+'/versions')).length,0);
  assert.equal((await get('/api/deployments/'+encodeURIComponent(brain)+'/releases')).length,0);
  result.assistantHistory='BOTH_SAVED_NO_RELEASE';
  await page.goto(ui+'/smart-brains/'+encodeURIComponent(brain)+'/responses');
  const panel=page.getByRole('complementary',{name:'Build with AI'});
  await panel.waitFor();
  for(const name of ['Autonomous','Quick edit']) {
    const mode=panel.getByRole('button',{name,exact:true});
    await mode.click();
    assert.equal(await mode.getAttribute('aria-pressed'),'true');
  }
  for(const width of [1280,390]){
    await page.setViewportSize({width,height:880});
    await page.waitForFunction(()=>document.documentElement.scrollWidth<=innerWidth+1);
    await page.screenshot({path:path.join(dir,'owner-'+width+'.png'), animations:'disabled'});
  }
  result.consoleWidths=[1280,390];
  assert.deepEqual(problems,[]);
  assert.ok((await ctx.request.post(api+'/api/platform/auth/logout',{maxRedirects:0})).ok());
  loggedIn = false;
  result.afterLogout=[await denied(sourcePath),await denied(historyPath)];
  if (monitoring) {
    assert.equal(await denied(fleet),401);
    const login=await ctx.request.post(api+'/api/platform/auth/login',{maxRedirects:0,
      data:{email:credentials.email,password:credentials.password}});
    assert.equal(login.status(),200);
    loggedIn=true;
    assert.equal((await login.json()).role,'PLATFORM_ADMIN');
    const id='staging-candidate';
    const report=await get(fleet);
    assert.ok(report.sources.some(s=>s.id===id && s.status==='AVAILABLE'));
    const current=await get(fleet+'/'+id);
    assert.ok(current.serverId===id && current.status==='FRESH' && current.complete && current.host && current.resources.length>0);
    const {points}=await get(fleet+'/'+id+'/history?range=1h');
    const times=[...new Set(points.map(row=>Date.parse(row.observedAt)))].sort((a,b)=>b-a);
    assert.ok(times.length>=3 && Date.now()-times[0]<150000 &&
      times[0]-times[1]<=120000 && times[1]-times[2]<=120000,'Fresh consecutive history is required');
    await page.setViewportSize({width:1280,height:900});
    await page.goto(ui+'/infrastructure/monitoring');
    await page.getByRole('heading',{name:'Servers & Resources'}).waitFor();
    await page.getByText(current.displayName,{exact:true}).first().waitFor();
    assert.deepEqual(problems,[]);
    result.monitoring={owner:403,anonymous:401,admin:200,resources:current.resources.length,points:times.length};
    assert.ok((await ctx.request.post(api+'/api/platform/auth/logout',{maxRedirects:0})).ok());
    loggedIn=false;
    assert.equal(await denied(fleet),401);
  }
  privateWrite(dir,'server-acceptance.private.json',result);
  console.log(JSON.stringify(result));
} finally {
  if(loggedIn) await ctx.request.post(api+'/api/platform/auth/logout',{maxRedirects:0}).catch(()=>{});
  await browser.close();
}
