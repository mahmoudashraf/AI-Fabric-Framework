import assert from "node:assert/strict";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";

if(process.env.VEGA_LIVE_QUALIFICATION!=="approved-finite-dual-agent")throw Error("Finite live qualification required");
const base="https://vega-investments-demo.46.224.145.148.sslip.io";
const {accessCode}=JSON.parse(readFileSync(process.env.VEGA_ACCESS_CODE_FILE));
const root="verification/python-live-cancel";mkdirSync(root,{recursive:true});
const browser=await chromium.launch(),context=await browser.newContext({viewport:{width:1280,height:1000}});
const report={at:new Date().toISOString(),recoveryAttempts:[]};
try{
 const admitted=await context.request.post(base+"/api/session",{headers:{Origin:base},data:{code:accessCode}});assert.equal(admitted.status(),200);
 const initial=await admitted.json(),page=await context.newPage();
 await page.goto(base);await page.getByRole("button",{name:"Try Python AI",exact:true}).click();
 const input=page.getByRole("textbox",{name:"Message Python assistant",exact:true});
 await input.fill("Help me prepare this application. Use the available information and ask for anything missing. Never invent facts.");
 const main=page.waitForResponse(r=>r.url()===base+"/api/assistant/python/messages"&&r.request().method()==="POST",{timeout:140000});
 await page.getByRole("button",{name:"Send to Python assistant",exact:true}).click();
 await page.waitForTimeout(350);
 const cancel=page.waitForResponse(r=>r.url()===base+"/api/assistant/python/cancel"&&r.request().method()==="POST");
 await page.getByRole("button",{name:"Stop",exact:true}).click();
 const stopped=await cancel;assert.equal(stopped.status(),200);assert.equal((await stopped.json()).cancelRequested,true);
 const ended=await main;assert.equal(ended.status(),409);report.cancelledStatus=ended.status();
 let recovered;
 for(let i=0;i<3;i++){
   await page.waitForTimeout(5000);
   await input.fill("What information is currently available to you? Only read it; do not change any fields.");
   const reply=page.waitForResponse(r=>r.url()===base+"/api/assistant/python/messages"&&r.request().method()==="POST",{timeout:140000});
   await page.getByRole("button",{name:"Send to Python assistant",exact:true}).click();
   const r=await reply,body=await r.json();report.recoveryAttempts.push({status:r.status(),message:body.message,error:body.error});
   writeFileSync(root+"/report.json",JSON.stringify(report,null,2));
   if(r.status()===200){recovered=body;break;}
   assert.equal(r.status(),409);
 }
 assert.ok(recovered,"A fresh user request must recover after cooperative cancellation");
 assert.equal(recovered.readiness.fields.completed,0);assert.equal(recovered.application.revision,initial.application.revision);
 assert.equal(recovered.python.messages.length,1);assert.equal(recovered.messages.length,0);
 assert.equal(recovered.application.declarationsConfirmed,false);
 await page.screenshot({path:root+"/recovered.png",fullPage:false});
 report.passed=true;console.log(JSON.stringify(report));
}finally{await context.close();await browser.close();writeFileSync(root+"/report.json",JSON.stringify(report,null,2));}
