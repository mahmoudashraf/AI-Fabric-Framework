import test from "node:test";
import assert from "node:assert/strict";
import { generateKeyPairSync } from "node:crypto";
import { SignJWT, decodeJwt } from "jose";
import { fixture, testEnv } from "./helpers.mjs";

function settings() {
  const { privateKey } = generateKeyPairSync("ed25519");
  return { privateKey, env: { ...testEnv, VEGA_PYTHON_URL: "https://python.example.test",
    VEGA_PYTHON_SIGNING_KEY_BASE64: Buffer.from(privateKey.export({type:"pkcs8",format:"pem"})).toString("base64"),
    VEGA_PYTHON_SERVICE_KEY: "python-service-" + "x".repeat(32) } };
}

test("Python gateway uses its own agent endpoint and history but shares real authorized writes", async () => {
  const {env} = settings(); let f, token;
  f = await fixture({env, transport: async (url, options) => {
    assert.equal(url, "https://python.example.test/v1/runs");
    token = options.headers.Authorization.slice(7);
    const claims = decodeJwt(token);
    assert.equal(claims.engine, "python");
    assert.equal(claims.customerId, testEnv.LOOMAI_CUSTOMER_ID);
    assert.equal(claims.exp - claims.iat, 180);
    const saved = await f.request("/api/internal/python/actions/execute", {method:"POST",
      headers:{Authorization:"Bearer "+token,"X-VEGA-PYTHON-KEY":env.VEGA_PYTHON_SERVICE_KEY},
      body:{actionId:"vega_update_application",params:{currency:"GBP"},idempotencyKey:"python-save"}});
    assert.equal(saved.status,200);
    return Response.json({success:true,answer:"Currency saved.",execution:{mode:"AUTONOMOUS",steps:1},
      effects:[{action:"vega_update_application",receiptId:saved.data.data.receiptId}]});
  }});
  try {
    const user = await f.session();
    const result = await f.request("/api/assistant/python/messages",{method:"POST",cookie:user.cookie,
      csrf:user.csrf,body:{query:"Save GBP"}});
    assert.equal(result.status,200);
    assert.equal(result.data.application.currency,"GBP");
    assert.equal(result.data.python.messages.length,1);
    assert.equal(result.data.messages.length,0);
    const replay = await f.request("/api/internal/python/receipts/python-save",{headers:{
      Authorization:"Bearer "+token,"X-VEGA-PYTHON-KEY":env.VEGA_PYTHON_SERVICE_KEY}});
    assert.equal(replay.status,200);
    assert.ok(replay.data.data.receiptId);
    const other=await f.session();
    assert.equal(other.application.currency,"");
    assert.equal(other.python.messages.length,0);
    assert.ok(!JSON.stringify(result.data).includes(token));
    assert.ok(!JSON.stringify(result.data).includes(env.VEGA_PYTHON_SERVICE_KEY));
  } finally { await f.close(); }
});

test("Python callbacks enforce exact session, app, thread, realm, expiry, scope and tool grant", async () => {
  const {env,privateKey}=settings(); let token;
  const f=await fixture({env,transport:async(_url,options)=>{
    token=options.headers.Authorization.slice(7);
    return Response.json({success:true,answer:"Read-only result.",execution:{mode:"AUTONOMOUS"}});
  }});
  try {
    const user=await f.session(),other=await f.session();
    await f.request("/api/assistant/python/messages",{method:"POST",cookie:user.cookie,csrf:user.csrf,body:{query:"Read"}});
    const original=decodeJwt(token), headers={Authorization:"Bearer "+token,"X-VEGA-PYTHON-KEY":env.VEGA_PYTHON_SERVICE_KEY};
    const endpoint="/api/internal/python/actions/execute";
    const body={actionId:"vega_update_application",params:{currency:"EUR"},idempotencyKey:"negative"};
    for(const change of [{sub:`vega:${other.id}`},{sid:other.id},{applicationId:other.application.id},
      {threadId:"foreign"},{customerId:"foreign"},{tenantId:"foreign"},{deploymentId:"foreign"},
      {exp:1},{iss:"foreign"},{aud:"foreign"},{scopes:["vega:read"]},{tools:["vega_update_application"]}]) {
      const modified=await new SignJWT({...original,...change}).setProtectedHeader({alg:"EdDSA"}).sign(privateKey);
      const r=await f.request(endpoint,{method:"POST",headers:{...headers,Authorization:"Bearer "+modified},body});
      assert.equal(r.status,403,JSON.stringify(change));
    }
    assert.equal((await f.request(endpoint,{method:"POST",headers:{...headers,"X-VEGA-PYTHON-KEY":"wrong"},body})).status,403);
    assert.equal((await f.request(endpoint,{method:"POST",headers,body:{...body,actionId:"vega_prepare_application"}})).status,403);
    assert.equal((await f.request(endpoint,{method:"POST",headers,body:{...body,params:{declarationsConfirmed:true}}})).status,400);
    assert.equal((await f.request(endpoint,{method:"POST",headers,body:{...body,params:{applicationId:other.application.id}}})).status,403);
    assert.equal((await f.request("/api/internal/actions/execute",{method:"POST",headers,body})).status,403);
    assert.equal(f.store.session(other.id).application.currency,"");
    assert.equal(f.store.session(user.id).application.revision,user.application.revision);
  } finally { await f.close(); }
});

test("Python entry never submits inference on open; CSRF and anonymous requests stay denied",async()=>{
  const {env}=settings();let calls=0;
  const f=await fixture({env,transport:async()=>{calls++;throw Error("Unexpected inference");}});
  try {
    const user=await f.session();
    await f.request("/api/workspace",{cookie:user.cookie});
    assert.equal(calls,0);
    assert.equal(f.store.pythonThread(user.id),null);
    const body={query:"Save GBP"};
    assert.equal((await f.request("/api/assistant/python/messages",{method:"POST",body})).status,401);
    assert.equal((await f.request("/api/assistant/python/messages",{method:"POST",cookie:user.cookie,body})).status,403);
    assert.equal((await f.request("/api/assistant/python/messages",{method:"POST",cookie:user.cookie,csrf:user.csrf,headers:{Origin:"https://evil.example"},body})).status,403);
    assert.equal(calls,0);
  }finally{await f.close();}
});

test("Unconfigured Python is honest and cannot block the existing manual application",async()=>{
  const f=await fixture();try{const u=await f.session();
    assert.equal(u.python.configured,false);
    assert.equal((await f.request("/api/assistant/python/messages",{method:"POST",cookie:u.cookie,csrf:u.csrf,body:{query:"Save"}})).status,503);
    assert.equal((await f.request("/api/application/sections/investment",{method:"PATCH",cookie:u.cookie,csrf:u.csrf,body:{currency:"GBP"}})).status,200);
    assert.equal(f.store.session(u.id).application.currency,"GBP");
    assert.equal(f.store.pythonThread(u.id),null);
  }finally{await f.close();}
});

test("Python Stop is pinned to its server-owned run and cannot cancel the other engine", async()=>{
  const {env}=settings();let runId, started;
  const began=new Promise(resolve=>{started=resolve;});
  const f=await fixture({env,transport:async(url,options)=>{
    const body=JSON.parse(options.body);
    if(url.endsWith("/v1/cancel")){
      assert.equal(body.run_id,runId);return Response.json({cancelRequested:true});
    }
    runId=body.run_id;started();
    return new Promise((_resolve,reject)=>options.signal.addEventListener("abort",()=>reject(new DOMException("Stopped","AbortError")),{once:true}));
  }});
  try{
    const u=await f.session();
    const pending=f.request("/api/assistant/python/messages",{method:"POST",cookie:u.cookie,csrf:u.csrf,body:{query:"Save draft"}});
    await began;
    const other=await f.request("/api/assistant/cancel",{method:"POST",cookie:u.cookie,csrf:u.csrf,body:{}});
    assert.equal(other.data.cancelRequested,false);
    const stopped=await f.request("/api/assistant/python/cancel",{method:"POST",cookie:u.cookie,csrf:u.csrf,body:{}});
    assert.equal(stopped.data.cancelRequested,true);
    assert.equal((await pending).status,409);
    assert.equal(f.store.pythonThread(u.id).messages.length,0);
    assert.equal(f.store.session(u.id).application.revision,u.application.revision);
  }finally{await f.close();}
});
