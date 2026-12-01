import assert from "node:assert/strict";
import { readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { fields } from "../shared/application.mjs";

if(process.env.VEGA_LIVE_QUALIFICATION!=="approved-finite-dual-agent")throw Error("Finite live qualification required");
const owner=JSON.parse(readFileSync(process.env.VEGA_PYTHON_OWNER_FILE));
const base="https://vega-investments-demo.46.224.145.148.sslip.io";
const root="verification/engine-handoff";mkdirSync(root,{recursive:true});
async function call(path,body,csrf){
  const r=await fetch(base+path,{method:body?"POST":"GET",signal:AbortSignal.timeout(190000),
    headers:{Origin:base,Cookie:owner.cookie,"Content-Type":"application/json",...(csrf?{"X-CSRF-Token":csrf}:{})},
    body:body?JSON.stringify(body):undefined});const result=await r.json();assert.equal(r.status,200,JSON.stringify(result));return result;
}
const before=await call("/api/workspace");assert.equal(before.brain.deploymentId,"dep-98994a4f");
assert.equal(before.readiness.fields.completed,31);
const report={at:new Date().toISOString(),applicationId:before.application.id,turns:[]};
for(const[engine,query]of[
  ["brain","Can you check the application I saved and tell me what remains before review? Do not change anything."],
  ["python","Change my preferred contact method to Phone and save it. Keep every other field unchanged."],
  ["brain","What contact method is currently saved? Please only check it, without making changes."]]){
  const prior=await call("/api/workspace");
  const actual=await call(engine==="brain"?"/api/assistant/messages":"/api/assistant/python/messages",{query},before.csrf);
  report.turns.push({engine,query,message:actual.message,application:actual.application});
  writeFileSync(root+"/report.json",JSON.stringify(report,null,2));
  assert.equal(actual.message.execution.mode,"AUTONOMOUS");assert.notEqual(actual.message.type,"ERROR");
  if(engine==="brain")assert.deepEqual(actual.application,prior.application,"A read-only goal must not write");
  else {
    assert.equal(actual.application.preferredContact,"Phone");
    for(const f of fields.filter(f=>f.name!=="preferredContact"))assert.equal(actual.application[f.name],prior.application[f.name],f.name);
    assert.equal(actual.message.effects.filter(x=>x.write&&x.success).length,1);
  }
  assert.equal(actual.application.declarationsConfirmed,false);
  console.log(JSON.stringify({engine,answer:actual.message.answer,pythonMessages:actual.python.messages.length,brainMessages:actual.messages.length}));
}
report.passed=true;writeFileSync(root+"/report.json",JSON.stringify(report,null,2));
console.log("Same application across both real agents, independent histories and read-only goals passed");
