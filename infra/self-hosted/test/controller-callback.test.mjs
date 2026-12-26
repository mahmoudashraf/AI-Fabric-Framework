import test from 'node:test';
import assert from 'node:assert/strict';
import {bindControllerCallback,privateControllerUrl} from '../controller-callback.mjs';

const installationId='owned-installation',server={name:'loomai-'+installationId,uuid:'owned-native-server',ip:'172.19.0.2'};
const config={mode:'server',isolatedLab:true,server:{address:server.ip},ports:{coolify:19800}};
function native(initial={sentinel_custom_url:'http://autodetected-wan.test:8000',is_sentinel_enabled:true}) {
  let current={...initial};const calls=[];
  return {calls,api:async(method,resource,body)=>{calls.push({method,resource,body});if(method==='PATCH')current={...current,...body};return {...current};}};
}
test('callback is explicit and bridge-reachable rather than container loopback, internal DNS or WAN autodetection',()=>{
  assert.equal(privateControllerUrl(config,server,installationId),'http://172.19.0.2:19800');
  for(const ip of ['127.0.0.1','0.0.0.0','198.51.100.17','localhost','coolify','172.32.0.1'])
    assert.throws(()=>privateControllerUrl({...config,server:{address:ip}},{...server,ip},installationId));
  assert.throws(()=>privateControllerUrl(config,{...server,name:'another-installation'},installationId));
  assert.throws(()=>privateControllerUrl(config,{...server,ip:'172.19.0.3'},installationId));
});
test('uses only the native per-server callback PATCH and preserves tokens and metrics settings',async()=>{
  const api=native(),result=await bindControllerCallback({config,installationId,server,api:api.api});
  assert.deepEqual(api.calls.map(call=>call.method),['GET','PATCH','GET']);
  assert(api.calls.every(call=>call.resource==='/servers/owned-native-server/sentinel'));
  assert.deepEqual(api.calls[1].body,{sentinel_custom_url:'http://172.19.0.2:19800'});
  assert.equal(result.saved,true);assert.equal(result.heartbeatVerified,false);
  assert.equal(result.sentinelRestart,'NATIVE_MODEL_HOOK_REQUESTED');
});
test('repeated correct callback is read-only and never requests another restart',async()=>{
  const api=native({sentinel_custom_url:'http://172.19.0.2:19800',is_sentinel_enabled:true});
  const result=await bindControllerCallback({config,installationId,server,api:api.api});
  assert.deepEqual(api.calls.map(call=>call.method),['GET']);assert.equal(result.changed,false);assert.equal(result.sentinelRestart,'NOT_REQUESTED');
});
test('missing sensitive visibility and ignored PATCH both fail without a success receipt',async()=>{
  const hidden=native({is_sentinel_enabled:true});
  await assert.rejects(bindControllerCallback({config,installationId,server,api:hidden.api}));
  assert.deepEqual(hidden.calls.map(call=>call.method),['GET']);
  await assert.rejects(bindControllerCallback({config,installationId,server,api:async()=>({sentinel_custom_url:'http://unchanged.test:8000'})}));
});
test('does not invent a production route or change separate-worker and non-lab server callbacks',async()=>{
  for(const selected of [{...config,isolatedLab:false},{mode:'lab'}]) {
    const api=native(),result=await bindControllerCallback({config:selected,installationId,server,api:api.api});
    assert.deepEqual(api.calls,[]);assert.equal(result.saved,false);assert.equal(result.heartbeatVerified,false);
  }
});
