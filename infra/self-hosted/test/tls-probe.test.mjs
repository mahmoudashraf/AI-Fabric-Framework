import test from 'node:test';
import assert from 'node:assert/strict';
import {curlArguments,parseCurlResponse,probePlan,validateResponse} from '../lab/probe-tls.mjs';

const suffix='172-19-0-2.sslip.io',app='https://actual-app.apps.'+suffix,installationId='awi_pub_'+'a'.repeat(32);
const input={runtimeUrl:'https://actual-runtime.'+suffix,appOrigin:app,installationId};
const byName=name=>probePlan(suffix,input).find(probe=>probe.name===name);
const response=value=>({status:200,headers:{},body:JSON.stringify(value)});
const wire=(metadata={},status=200)=>'HTTP/1.1 '+status+' OK\r\nContent-Type: application/json\r\n\r\n{"status":"UP"}'
  +'\n__LOOMAI_TLS_PROBE__'+JSON.stringify({http_code:status,ssl_verify_result:0,remote_ip:'127.0.0.1',...metadata});

test('core-only probe never invents app or runtime identity',()=>{
  const plan=probePlan(suffix);
  assert.deepEqual(plan.map(probe=>probe.name),['api','console','engage']);
  assert.equal(plan[2].url,'https://apps.'+suffix+'/health');
});

test('actual native app/runtime URLs retain their hostname and require exact public identity',()=>{
  const plan=probePlan(suffix,input);
  assert.equal(plan.find(probe=>probe.name==='runtime').url,input.runtimeUrl+'/actuator/health/readiness');
  assert.equal(plan.find(probe=>probe.name==='app-bootstrap').requestOrigin,app);
  assert.equal(plan.find(probe=>probe.name==='app-bootstrap').installationId,installationId);
  for(const patch of [{runtimeUrl:'http://actual-runtime.'+suffix},{runtimeUrl:'https://api.'+suffix},
    {runtimeUrl:'https://actual-runtime.'+suffix+'.evil'},{appOrigin:'https://nested.app.apps.'+suffix},
    {appOrigin:app+':8443'},{appOrigin:app+'/?installation=x'},{installationId:'awi_pub_fake'},
    {appOrigin:undefined},{extra:'not-supported'}])assert.throws(()=>probePlan(suffix,{...input,...patch}));
});

test('curl uses the private CA, exact SNI host and fixed owned-server loopback without bypass or redirect flags',()=>{
  const probe=byName('app-bootstrap'),args=curlArguments(probe);
  assert.equal(args[args.indexOf('--cacert')+1],'/var/lib/loomai-install/state/lab-tls/ca.pem');
  assert.equal(args[args.indexOf('--resolve')+1],'api.'+suffix+':443:127.0.0.1');
  assert.equal(args[args.indexOf('--header')+1],'Origin: '+app);
  assert.equal(args.at(-1),probe.url);
  for(const flag of ['-k','--insecure','--location','-L'])assert(!args.includes(flag));
  assert.throws(()=>curlArguments({url:'https://user:password@api.'+suffix+'/health'}));
});

test('curl parser rejects verification failures, external connections and conflicting status',()=>{
  assert.deepEqual(parseCurlResponse(wire()),{status:200,headers:{'content-type':'application/json'},body:'{"status":"UP"}'});
  assert.throws(()=>parseCurlResponse(wire({ssl_verify_result:18})));
  assert.throws(()=>parseCurlResponse(wire({remote_ip:'203.0.113.10'})));
  assert.throws(()=>parseCurlResponse(wire({http_code:404})));
  assert.throws(()=>parseCurlResponse('missing-curl-metadata'));
});

test('service validation distinguishes self-hosted API, real Engage shell and readiness',()=>{
  validateResponse(byName('api'),response({mode:'SELF_HOSTED',customerIdentityProvider:'LOCAL'}));
  validateResponse(byName('app-shell'),response({status:'UP',service:'loomai-engage-standalone-workspace'}));
  assert.throws(()=>validateResponse(byName('api'),response({mode:'SAAS',customerIdentityProvider:'LOCAL'})));
  assert.throws(()=>validateResponse(byName('app-shell'),response({status:'UP',service:'other-service'})));
  assert.throws(()=>validateResponse(byName('runtime'),response({status:'DOWN'})));
  assert.throws(()=>validateResponse(byName('console'),{status:302,headers:{location:'https://external.test'},body:''}));
});

test('app bootstrap must bind exact installation, app origin, CORS and owned HTTPS assets',()=>{
  const probe=byName('app-bootstrap'),value={schemaVersion:'loomai-ai-workspace-app-bootstrap-v1',installationId,
    delivery:{mode:'standalone',appUrl:app},installer:{url:'https://api.'+suffix+'/api/public/ai-workspace/install.js'}};
  const accepted={...response(value),headers:{'access-control-allow-origin':app}};
  validateResponse(probe,accepted);
  for(const patch of [{installationId:'awi_pub_'+'b'.repeat(32)},{delivery:{mode:'embedded',appUrl:app}},
    {delivery:{mode:'standalone',appUrl:'https://other.apps.'+suffix}},{installer:{url:'http://api.'+suffix+'/install.js'}},
    {installer:{url:'https://external.test/install.js'}}])assert.throws(()=>validateResponse(probe,{...accepted,body:JSON.stringify({...value,...patch})}));
  assert.throws(()=>validateResponse(probe,{...accepted,headers:{'access-control-allow-origin':'*'}}));
  assert.throws(()=>validateResponse(probe,{status:404,headers:{},body:'unavailable'}));
});

test('unknown app must remain unavailable and shell config must identify the exact HTTPS API',()=>{
  validateResponse(byName('unknown-app'),{status:404,headers:{},body:''});
  validateResponse(byName('unknown-app'),{status:403,headers:{},body:'Invalid CORS request'});
  for(const status of [200,401,500,503])assert.throws(()=>validateResponse(byName('unknown-app'),{status,headers:{},body:''}));
  assert.throws(()=>validateResponse(byName('unknown-app'),{status:200,headers:{},body:''}));
  assert.throws(()=>validateResponse(byName('unknown-app'),{status:404,headers:{'access-control-allow-origin':'*'},body:''}));
  const probe=byName('app-runtime-config');
  validateResponse(probe,{status:200,headers:{},body:'window.__LOOMAI_ENGAGE_CONFIG__='+JSON.stringify({platformApiBaseUrl:probe.expectedApi})+';\n'});
  assert.throws(()=>validateResponse(probe,{status:200,headers:{},body:'window.__LOOMAI_ENGAGE_CONFIG__='+JSON.stringify({platformApiBaseUrl:'http://127.0.0.1:19888',comment:probe.expectedApi})+';'}));
});
