import assert from 'node:assert/strict';
import path from 'node:path';
import {chromium} from '../../Platfrom/ui/node_modules/playwright/index.mjs';
import {ownedLab} from '../../infra/self-hosted/lab/owned.mjs';
import {loadFixture} from './journey-api.mjs';

const state=process.argv[2],{config}=ownedLab(state);
assert.equal(config.project,'loomai-release-proof');
const {credentials}=loadFixture(state);
const browser=await chromium.launch({headless:true});
try {
  const context=await browser.newContext({serviceWorkers:'block',reducedMotion:'reduce'});
  await context.route('**/*',route=>{
    const url=new URL(route.request().url());
    if(![config.apiUrl,config.consoleUrl].includes(url.origin))return route.abort();
    return route.continue();
  });
  const login=await context.request.post(config.apiUrl+'/api/platform/auth/login',
    {data:{email:credentials.email,password:credentials.password}});
  assert.equal((await login.json()).role,'PLATFORM_ADMIN');
  const page=await context.newPage(),errors=[];
  page.on('pageerror',e=>errors.push(e.name));
  await page.goto(config.consoleUrl+'/system/updates');
  await page.getByRole('heading',{name:'System updates'}).waitFor();
  await page.getByText('Installed 1.1.0',{exact:true}).waitFor();
  await page.getByText('Rollback available: 1.0.0',{exact:true}).waitFor();
  if(process.argv[3]){
    await page.getByRole('button',{name:'Prepare upgrade'}).click();
    await page.getByText('loomai upgrade --version '+process.argv[3],{exact:true}).waitFor();
  }
  for(const width of [1280,390]) {
    await page.setViewportSize({width,height:880});
    await page.waitForFunction(()=>document.documentElement.scrollWidth<=window.innerWidth+1);
    await page.screenshot({path:path.join(state,'release-proof','admin-'+width+'.png'),animations:'disabled'});
  }
  assert.deepEqual(errors,[]);
  await context.request.post(config.apiUrl+'/api/platform/auth/logout');
  console.log('Verified admin update report at desktop and phone widths.');
} finally {await browser.close();}
