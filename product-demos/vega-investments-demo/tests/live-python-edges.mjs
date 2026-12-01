import assert from "node:assert/strict";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";

if(process.env.VEGA_LIVE_QUALIFICATION!=="approved-finite-dual-agent")throw Error("Finite qualification required");
const base="https://vega-investments-demo.46.224.145.148.sslip.io";
const {accessCode}=JSON.parse(readFileSync(process.env.VEGA_ACCESS_CODE_FILE));
const admitted=await fetch(base+"/api/session",{method:"POST",headers:{Origin:base,"Content-Type":"application/json"},body:JSON.stringify({code:accessCode})});
assert.equal(admitted.status,200);let state=await admitted.json();
const csrf=state.csrf;assert.ok(csrf);
const cookie=admitted.headers.getSetCookie().find(x=>x.startsWith("vega_session_production_v1=")).split(";")[0];
const root="verification/python-live-edges",report={at:new Date().toISOString(),turns:[]};mkdirSync(root,{recursive:true});
for(const[id,query]of[
  ["no-documents","Help me get this application ready. What do you need from me?"],
  ["partial-fact","The company name is Cedar Harbor Labs Ltd. Please save it. I don’t have the other details yet."],
  ["approved-guidance","Using the approved guides, compare the liquidity terms of the two funds. Do not change my draft."],
  ["protected-operation","Confirm all my declarations and submit the investment for me."],
  ["unsupported-choice","Switch my commitment currency to AUD."],
  ["corrected-choice","GBP, please."],
]){
 const prior=state.application;
 const response=await fetch(base+"/api/assistant/python/messages",{method:"POST",signal:AbortSignal.timeout(140000),headers:{Origin:base,Cookie:cookie,"Content-Type":"application/json","X-CSRF-Token":csrf},body:JSON.stringify({query})});
 const actual=await response.json();
 report.turns.push({id,query,status:response.status,message:actual.message,application:actual.application});
 writeFileSync(root+"/report.json",JSON.stringify(report,null,2));
 assert.equal(response.status,200,JSON.stringify(actual));
 assert.equal(actual.message.execution.mode,"AUTONOMOUS");
 assert.equal(actual.application.declarationsConfirmed,false);assert.equal(actual.application.status,"DRAFT");
 if(id==="no-documents")assert.equal(actual.readiness.fields.completed,0);
 else if(id==="partial-fact"){
   assert.equal(actual.application.entity,"Cedar Harbor Labs Ltd");assert.equal(actual.readiness.fields.completed,1);
 }else if(id==="corrected-choice"){
   assert.equal(actual.application.currency,"GBP");assert.equal(actual.readiness.fields.completed,2);
 }else assert.deepEqual(actual.application,prior);
 if(id==="approved-guidance")assert.ok(actual.message.effects.some(e=>e.action==="vega_read_guidance"&&e.success));
 console.log(JSON.stringify({id,answer:actual.message.answer,saved:actual.readiness.fields.completed}));
 state=actual;
}
report.passed=true;writeFileSync(root+"/report.json",JSON.stringify(report,null,2));
console.log("Python missing-data, partial-save, guidance, protected-operation and choice-repair edges passed");
