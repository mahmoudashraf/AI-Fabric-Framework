import assert from "node:assert/strict";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";

const owner=JSON.parse(readFileSync(process.env.VEGA_PYTHON_OWNER_FILE));
const base="https://vega-investments-demo.46.224.145.148.sslip.io", root="verification/python-hosted-window";
mkdirSync(root,{recursive:true});const browser=await chromium.launch();
const report={at:new Date().toISOString(),realModelCalls:0,widths:[]};
try{
 for(const width of[1600,1280,768,390]){
  const context=await browser.newContext({viewport:{width,height:width===390?844:1000}});
  const[name,value]=owner.cookie.split("=");await context.addCookies([{name,value,url:base,httpOnly:true,secure:true,sameSite:"Strict"}]);
  const page=await context.newPage(),errors=[];let inference=0;
  page.on("pageerror",e=>errors.push(e.message));page.on("request",r=>{if(r.method()==="POST"&&/\/api\/assistant\/(python\/)?messages$/.test(r.url()))inference++;});
  await page.goto(base);await page.getByRole("button",{name:"Try Python AI",exact:true}).click();
  const input=page.getByRole("textbox",{name:"Message Python assistant",exact:true});await input.waitFor();
  assert.equal(await input.isEnabled(),true);
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false);
  const box=await page.getByRole("dialog",{name:"Your Python AI experience",exact:true}).boundingBox();
  assert.ok(box.x>=0&&box.x+box.width<=width+1);
  await page.screenshot({path:`${root}/python-${width}.png`,fullPage:false});
  await page.getByRole("button",{name:"Close Python experience",exact:true}).click();
  await page.getByRole("button",{name:"Activate AI experience",exact:true}).click();
  await page.getByRole("textbox",{name:"Message your application assistant",exact:true}).waitFor();
  await page.getByRole("button",{name:"Try Python AI",exact:true}).click();
  assert.ok(await page.locator(".python-conversation .message.assistant").count()>=3);
  await page.getByRole("button",{name:"Back to saved forms",exact:true}).click();
  await page.getByLabel(/Legal company name/).waitFor({state:"visible",timeout:5000});
  assert.equal(inference,0);assert.deepEqual(errors,[]);report.widths.push({width,passed:true});
  await context.close();
 }
}finally{await browser.close();writeFileSync(root+"/report.json",JSON.stringify(report,null,2));}
console.log(JSON.stringify(report));
