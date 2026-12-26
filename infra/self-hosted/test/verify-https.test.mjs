import test from 'node:test';
import assert from 'node:assert/strict';
import {verifyHttps} from '../verify-https.mjs';

const config = {mode:'server', apiUrl:'https://api.example.org',consoleUrl:'https://console.example.org',
  engageUrl:'https://apps.example.org', profiles:['engage']};
function fixture(override) {
  return {attempts:3, pause:async()=>{}, fetcher:async(url,options)=>{
    assert.equal(options.redirect,'error');
    assert.equal(options.cache,'no-store');
    assert.equal(options.headers,undefined);
    const replacement = override?.(url);
    if (replacement) return replacement;
    if (url.endsWith('/installation')) return Response.json({mode:'SELF_HOSTED',customerIdentityProvider:'LOCAL',setupRequired:false});
    if (url.endsWith('/health')) return Response.json({status:'UP'});
    if (url.endsWith('/')) return new Response('<script src="/runtime-config.js"></script>', {headers:{'Content-Type':'text/html'}});
    return new Response(url.startsWith(config.engageUrl)
      ? 'window.__LOOMAI_ENGAGE_CONFIG__={"platformApiBaseUrl":"https://api.example.org"};'
      : 'window.__PLATFORM_RUNTIME_CONFIG__ = Object.freeze({ apiBaseUrl: "https://api.example.org" });',
      {headers:{'Content-Type':'application/javascript; charset=utf-8'}});
  }};
}

test('a transient 503 restarts the three-success requirement',async()=>{
  let samples=0;
  const opts=fixture(url=>url.endsWith('/installation') && ++samples===3 && new Response(null,{status:503}));
  const result=await verifyHttps(config,{...opts,attempts:6});
  assert.equal(result.attempts,6);
  assert.equal(result.cloudCutoverQualified,false);
});
test('an optional Engage is not inferred from a domain',async()=>{
  const result=await verifyHttps({...config,profiles:[]},fixture(url=>url.startsWith(config.engageUrl) && new Response(null,{status:404})));
  assert.equal(result.engage,false);
});
test('wrong identity, redirects, proxy HTML fallback and incorrect API wiring are not readiness',async()=>{
  for (const override of [
    url=>url.endsWith('/installation') && Response.json({mode:'SAAS',customerIdentityProvider:'SUPABASE',setupRequired:false}),
    url=>url.endsWith('/installation') && Response.json({mode:'SELF_HOSTED',customerIdentityProvider:'LOCAL',setupRequired:true}),
    url=>url.endsWith('/health') && new Response('<html>login</html>',{headers:{'Content-Type':'text/html'}}),
    url=>url.startsWith(config.engageUrl) && new Response(null,{status:302}),
    url=>url.startsWith(config.consoleUrl) && url.endsWith('.js') && new Response('apiBaseUrl:"https://wrong.example.org"',{headers:{'Content-Type':'text/javascript'}}),
    url=>url.startsWith(config.engageUrl) && url.endsWith('.js') && new Response('"platformApiBaseUrl":"https://api.example.org.evil"',{headers:{'Content-Type':'text/javascript'}}),
  ]) await assert.rejects(verifyHttps(config,fixture(override)),/No stable/);
});
test('rejects unsafe or ambiguous input before connecting',async()=>{
  let attempts=0;
  for(const patch of [{mode:'lab'},{isolatedLab:true},{consoleUrl:'http://example.org'},{apiUrl:'https://user@example.org'},
    {apiUrl:config.consoleUrl},{engageUrl:'https://example.org/path'}]) {
    await assert.rejects(verifyHttps({...config,...patch},fixture(()=>{attempts++;})));
  }
  assert.equal(attempts,0);
});
