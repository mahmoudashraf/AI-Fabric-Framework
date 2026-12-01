import assert from "node:assert/strict";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "playwright";
import { missingInformationCases } from "./missing-information-cases.mjs";

if (process.env.VEGA_LIVE_QUALIFICATION !== "approved-finite-dual-agent")
  throw Error("Explicit finite live qualification required");
const base = "https://vega-investments-demo.46.224.145.148.sslip.io";
const { accessCode } = JSON.parse(readFileSync(process.env.VEGA_ACCESS_CODE_FILE));
const engines = process.env.VEGA_LIVE_ENGINES?.split(",") || ["brain", "python"];
assert.ok(engines.every(x => ["brain", "python"].includes(x)));
const root = process.env.VEGA_LIVE_OUTPUT || "verification/dual-agent";
mkdirSync(root, {recursive:true});
const caseIndex=Number(process.env.VEGA_LIVE_CASE_INDEX||0);
assert.ok(Number.isInteger(caseIndex)&&caseIndex>=0&&caseIndex<missingInformationCases.length);
const example = missingInformationCases[caseIndex], report = {at:new Date().toISOString(), case:example.id, cases:[]};
const browser = await chromium.launch();
try {
  for(const engine of engines) {
    const viewport={width:example.width,height:example.width===390?844:1050};
    const context = await browser.newContext({viewport,...(process.env.VEGA_LIVE_RECORD==="1"?
      {recordVideo:{dir:root+"/raw-video",size:viewport}}:{})});
    if(process.env.VEGA_LIVE_RECORD==="1")await context.addInitScript(()=>{
      document.addEventListener("DOMContentLoaded",()=>{
        const dot=document.createElement("div");dot.style.cssText="position:fixed;left:-100px;top:-100px;width:28px;height:28px;border:2px solid #1d8bff;background:#1d8bff20;border-radius:50%;pointer-events:none;z-index:9999;transform:translate(-50%,-50%)";document.body.append(dot);
        document.addEventListener("pointermove",e=>{dot.style.left=e.clientX+"px";dot.style.top=e.clientY+"px";});
        document.addEventListener("pointerdown",()=>dot.animate([{transform:"translate(-50%,-50%) scale(1)"},{transform:"translate(-50%,-50%) scale(1.6)"},{transform:"translate(-50%,-50%) scale(1)"}],{duration:450}));
      });
    });
    const admitted = await context.request.post(base+"/api/session", {headers:{Origin:base},data:{code:accessCode}});
    assert.equal(admitted.status(),200);const initial=await admitted.json();
    assert.equal(initial.brain.deploymentId,"dep-98994a4f");
    assert.equal(initial.readiness.fields.completed,0);
    for(const doc of example.documents){
      const upload=await context.request.post(base+"/api/uploads/registry",{headers:{Origin:base,
        "X-CSRF-Token":initial.csrf,"Content-Type":doc.type||"application/pdf","X-File-Name":doc.name||doc.file},
        data:doc.file?readFileSync("public/examples/"+doc.file):Buffer.from(doc.text)});
      assert.equal(upload.status(),201);
    }
    const page=await context.newPage(), errors=[];page.on("pageerror",e=>errors.push(e.message));
    await page.goto(base);
    if(process.env.VEGA_LIVE_RECORD==="1")await page.waitForTimeout(2500);
    await page.getByRole("button",{name:engine==="brain"?"Activate AI experience":"Try Python AI",exact:true}).click();
    const input=page.getByRole("textbox",{name:engine==="brain"?"Message your application assistant":"Message Python assistant",exact:true});
    const result={engine,applicationId:initial.application.id,turns:[]};report.cases.push(result);
    const expected={...example.known};
    for(const [i,turn]of example.turns.entries()) {
      Object.assign(expected,turn.supplied);
      await input.fill(turn.query);
      if(process.env.VEGA_LIVE_RECORD==="1")await page.waitForTimeout(2500);
      const endpoint=base+(engine==="brain"?"/api/assistant/messages":"/api/assistant/python/messages");
      const reply=page.waitForResponse(r=>r.url()===endpoint&&r.request().method()==="POST",{timeout:190000});
      await page.getByRole("button",{name:engine==="brain"?"Send message":"Send to Python assistant",exact:true}).click();
      const response=await reply, actual=await response.json();
      result.turns.push({query:turn.query,status:response.status(),message:actual.message,
        application:actual.application,readiness:actual.readiness});
      writeFileSync(root+"/report.json",JSON.stringify(report,null,2));
      assert.equal(response.status(),200,JSON.stringify(actual));
      assert.equal(actual.message.execution.mode,"AUTONOMOUS");
      assert.notEqual(actual.message.type,"ERROR",actual.message.answer);
      for(const[key,value]of Object.entries(expected))assert.equal(actual.application[key],value,`${engine} turn${i+1} ${key}`);
      for(const key of turn.missing)assert.equal(actual.application[key],"",`${key} must remain unknown`);
      assert.equal(actual.application.declarationsConfirmed,false);
      assert.equal(actual.application.status,"DRAFT");
      console.log(JSON.stringify({engine,turn:i+1,saved:actual.readiness.fields.completed,
        state:actual.message.execution.state,answer:actual.message.answer}));
      await page.screenshot({path:`${root}/${engine}-turn-${i+1}.png`,fullPage:false});
      if(process.env.VEGA_LIVE_RECORD==="1")await page.waitForTimeout(6000);
      if(process.env.VEGA_LIVE_SESSION_DIRECTORY) {
        const cookie=(await context.cookies()).find(x=>x.name==="vega_session_production_v1");assert.ok(cookie);
        writeFileSync(`${process.env.VEGA_LIVE_SESSION_DIRECTORY}/${engine}-journey-owner.private.json`,
          JSON.stringify({sessionId:cookie.value,cookie:`${cookie.name}=${cookie.value}`,applicationId:actual.application.id,
            conversationId:actual.message.conversationId}),{mode:0o600});
      }
    }
    if(engine==="python")await page.getByRole("button",{name:"Back to saved forms",exact:true}).click();
    else await page.getByRole("button",{name:"Return to forms",exact:true}).click();
    const refreshed=await context.request.get(base+"/api/workspace");const saved=await refreshed.json();
    assert.equal(saved.readiness.fields.completed,31);
    assert.equal(saved.messages.length,engine==="python"?0:3);
    assert.equal(saved.python?.messages?.length || 0,engine==="python"?3:0);
    await page.reload();await page.getByRole("heading",{name:"Corporate investor application"}).waitFor();
    await page.screenshot({path:`${root}/${engine}-saved-forms.png`,fullPage:false});
    if(process.env.VEGA_LIVE_RECORD==="1")await page.waitForTimeout(5000);
    assert.deepEqual(errors,[]);await context.close();
  }
}finally{await browser.close();writeFileSync(root+"/report.json",JSON.stringify(report,null,2));}
console.log("Live dual-agent journey passed");
