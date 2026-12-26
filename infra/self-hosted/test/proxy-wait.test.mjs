import {test} from 'node:test';
import assert from 'node:assert/strict';
import {startInitialProxy,waitForProxy} from '../ingress.mjs';

test('initial startup uses the registered server only and leaves even a stopped proxy alone',()=>{
  const installationId='6fc6faaf-6119-4603-889d-71f9c3ba3b4b';
  const server={uuid:'coolify-server-01',name:'loomai-'+installationId};
  let existing='stopped-container';
  const calls=[];
  const rt={identity:{installationId},docker:(...args)=>{
    assert.ok(args.includes('-aq')&&args.includes('name=^/coolify-proxy$'));
    return existing;
  },exec:(service,args)=>calls.push([service,args.at(-1)])};
  startInitialProxy(rt,server);
  assert.equal(calls.length,0);
  existing='';
  assert.throws(()=>startInitialProxy(rt,{...server,name:'localhost'}),/identity/);
  assert.throws(()=>startInitialProxy(rt,{...server,uuid:'invalid"server'}),/identity/);
  startInitialProxy(rt,server);
  assert.equal(calls.length,1);
  assert.equal(calls[0][0],'coolify');
  assert.ok(calls[0][1].includes(server.uuid)&&calls[0][1].includes(server.name));
  assert.match(calls[0][1],/CheckProxy::run.*StartProxy::run/s);
});

test('waits for asynchronous creation and health on the registered network',async()=>{
  let tick=0;
  const rt={docker:(cmd,...args)=>{
    if(cmd==='ps'){assert.ok(args.includes('name=^/coolify-proxy$'));return tick?'id':'';}
    assert.equal(cmd,'inspect');
    return JSON.stringify([{Name:'/coolify-proxy',Id:'id',State:{Running:true,Health:{Status:tick===2?'healthy':'starting'}},
      NetworkSettings:{Networks:{coolify:{}}}}]);
  }};
  await waitForProxy(rt,'coolify',3,async()=>{tick++});
  assert.equal(tick,2);
  await assert.rejects(waitForProxy(rt,'other',1),/verified destination/);
  await assert.rejects(waitForProxy({docker:()=>''},'coolify',1),/Timed out/);
})
