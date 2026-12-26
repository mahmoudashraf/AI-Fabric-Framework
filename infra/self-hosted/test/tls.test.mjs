import test from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {mkdtempSync,readFileSync,rmSync,symlinkSync} from 'node:fs';
import {request as httpsRequest} from 'node:https';
import {connect} from 'node:net';
import {createServer as tlsServer} from 'node:tls';
import {PassThrough} from 'node:stream';
import os from 'node:os';
import path from 'node:path';
import {certificateInfo,ensureCertificates,proxyCertificateLocation,tlsEnvironment} from '../lab/tls.mjs';
import {assertTlsBinding,connectTarget,tlsNames} from '../lab/tls-policy.mjs';
import {connectProxy} from '../lab/tunnel.mjs';
import {proxyModel} from '../ingress.mjs';

const suffix='172-19-0-2.sslip.io';
const binding={schemaVersion:1,installationId:'ee9c4bd7-9843-4a33-af1f-25012ec5bdc5',outerInstallationId:'outer-owned',
  serverUuid:'native-server',destinationUuid:'native-destination',suffix};
const policy={suffix,ports:{api:19888,console:19881,engage:19882,coolify:19800}};
function fixture(t) {
  const root=mkdtempSync(path.join(os.tmpdir(),'loomai-tls-test-'));t.after(()=>rmSync(root,{recursive:true,force:true}));
  return path.join(root,'tls');
}
const digest=file=>createHash('sha256').update(readFileSync(file)).digest('hex');

test('creates stable private CA and leaf covering exactly both native zones',t=>{
  const folder=fixture(t),info=ensureCertificates(folder,binding);
  const before=Object.fromEntries(['ca-key.pem','ca.pem','leaf-key.pem','leaf.pem'].map(name=>[name,digest(path.join(folder,name))]));
  assert.equal(info.appsDomain,'apps.'+suffix);assert.deepEqual(info.sans,['*.'+suffix,'*.apps.'+suffix]);
  assert.match(info.spkiSha256,/^[A-Za-z0-9+/]{43}=$/);
  assert.deepEqual(ensureCertificates(folder,{...binding}),info);
  for(const [name,sha] of Object.entries(before))assert.equal(digest(path.join(folder,name)),sha);
  assert.throws(()=>ensureCertificates(folder,{...binding,serverUuid:'another'}));
  assert.equal(digest(path.join(folder,'ca-key.pem')),before['ca-key.pem']);
});

test('rejects redirected certificate inputs and unexpected wildcard zones',t=>{
  const folder=fixture(t);ensureCertificates(folder,binding);
  rmSync(path.join(folder,'leaf.pem'));symlinkSync(path.join(folder,'ca.pem'),path.join(folder,'leaf.pem'));
  assert.throws(()=>certificateInfo(folder,suffix));
  for(const value of ['localhost','../sslip.io','x..sslip.io','bad_.sslip.io','-bad.sslip.io','a'.repeat(64)+'.test'])assert.throws(()=>tlsNames(value));
});

test('normal TLS validates the lab chain and hostname and rejects wrong hosts and roots',async t=>{
  const folder=fixture(t);ensureCertificates(folder,binding);
  const other=fixture(t);ensureCertificates(other,{...binding,installationId:'other-ca'});
  const server=tlsServer({key:readFileSync(path.join(folder,'leaf-key.pem')),cert:readFileSync(path.join(folder,'leaf.pem'))},socket=>{
    socket.on('error',()=>{});socket.on('data',()=>socket.end('HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK'));
  });
  server.on('tlsClientError',()=>{});await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(()=>new Promise(resolve=>server.close(resolve)));
  const get=(servername,ca)=>new Promise((resolve,reject)=>{
    const request=httpsRequest({hostname:'127.0.0.1',port:server.address().port,servername,ca,rejectUnauthorized:true},response=>{
      response.resume();response.once('end',()=>resolve(response.statusCode));
    });request.once('error',reject);request.end();
  });
  const ca=readFileSync(path.join(folder,'ca.pem'));
  assert.equal(await get('runtime.'+suffix,ca),200);assert.equal(await get('first.apps.'+suffix,ca),200);
  await assert.rejects(get('first.nested.apps.'+suffix,ca),{code:'ERR_TLS_CERT_ALTNAME_INVALID'});
  await assert.rejects(get('lookalike.example.test',ca),{code:'ERR_TLS_CERT_ALTNAME_INVALID'});
  await assert.rejects(get('first.apps.'+suffix,readFileSync(path.join(other,'ca.pem'))));
});

test('TLS metadata cannot cross installation, placement or production boundaries',()=>{
  const identity={installationId:binding.installationId,config:{mode:'server',isolatedLab:true}};
  const registration={serverUuid:binding.serverUuid,destinationUuid:binding.destinationUuid,publicDomainSuffix:suffix};
  assert.equal(assertTlsBinding(binding,identity,registration),binding);
  assert.throws(()=>assertTlsBinding(binding,{...identity,config:{mode:'server'}},registration));
  assert.throws(()=>assertTlsBinding(binding,identity,{...registration,destinationUuid:'other'}));
  assert.throws(()=>assertTlsBinding({...binding,installationId:'other'},identity,registration));
});

test('Engage wildcard is anchored, one label, low priority, and never asks HTTP-01 for a wildcard',()=>{
  const selected=proxyModel({identity:{installationId:binding.installationId},config:{isolatedLab:true,profiles:['engage']},
    network:'coolify',suffix,certificateResolver:null,localTls:true});
  const labels=selected.model.services.engage.labels,id='loomai-ee9c4bd79843-engage',rule=labels[`traefik.http.routers.${id}-apps-tls.rule`];
  const regex=new RegExp(rule.slice('HostRegexp(`'.length,-2));
  for(const host of ['first.apps.'+suffix,'second.apps.'+suffix])assert(regex.test(host));
  for(const host of ['runtime.'+suffix,'apps.'+suffix,'bad.nested.apps.'+suffix,'a.apps.'+suffix+'.evil','-bad.apps.'+suffix])assert(!regex.test(host));
  assert.equal(labels[`traefik.http.routers.${id}-apps-tls.priority`],'10');
  assert.equal(labels[`traefik.http.routers.${id}-tls.priority`],'100');
  assert(!Object.keys(labels).some(key=>key.includes('certresolver')));
  assert.equal(selected.origins.engage,'https://apps.'+suffix);
  assert.deepEqual(selected.model.services.api.networks.proxy.aliases,['loomai-platform-api-ee9c4bd79843']);
});

test('environment updates preserve authority and direct Console settings, without wildcard CORS or TLS bypass',()=>{
  const backend={JAVA_TOOL_OPTIONS:'-Doperator.setting=kept',PLATFORM_CORS_ALLOWED_ORIGINS:'http://127.0.0.1:19881',
    PLATFORM_INSTALLATION_BOOTSTRAP_TOKEN:'same-private-token',AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY:'same-key'};
  const original=structuredClone(backend),engage={CONSOLE_FRAME_ANCESTORS:'http://127.0.0.1:19881',OPERATOR_VALUE:'keep'};
  const result=tlsEnvironment(backend,engage,binding);
  assert.deepEqual(backend,original);assert.equal(result.backend.AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY,'same-key');
  assert.equal(result.backend.PLATFORM_INSTALLATION_BOOTSTRAP_TOKEN,'same-private-token');
  assert.equal(result.backend.LOOMAI_APP_DOMAIN,'apps.'+suffix);
  assert.equal(result.backend.PLATFORM_AI_WORKSPACE_STANDALONE_BASE_DOMAIN,result.backend.LOOMAI_APP_DOMAIN);
  assert.equal(result.backend.PLATFORM_CORS_ALLOWED_ORIGINS,'http://127.0.0.1:19881,https://console.'+suffix);
  assert(!JSON.stringify(result).includes('ignoreHTTPSErrors'));assert(!result.backend.PLATFORM_CORS_ALLOWED_ORIGINS.includes('*'));
  assert.equal(result.engage.OPERATOR_VALUE,'keep');assert.equal(result.engage.PLATFORM_API_BASE_URL,'https://api.'+suffix);
  assert.deepEqual(tlsEnvironment(result.backend,result.engage,binding),result);
  assert.throws(()=>tlsEnvironment({JAVA_TOOL_OPTIONS:'-Djavax.net.ssl.trustStore=/operator/store'},engage,binding));
});

test('file-provider certificates require the exact healthy native proxy bind',()=>{
  const proxy={State:{Running:true,Health:{Status:'healthy'}},Config:{Cmd:['--providers.file.directory=/traefik/dynamic/','--providers.file.watch=true']},
    Mounts:[{Type:'bind',Destination:'/traefik',Source:'/data/coolify/proxy',RW:true}]};
  const location=proxyCertificateLocation(proxy,'ee9c4bd79843');
  assert.equal(location.dynamic,'/data/coolify/proxy/dynamic/loomai-ee9c4bd79843-lab-tls.toml');
  assert.equal(location.configurationText,'[[tls.certificates]]\ncertFile = "/traefik/loomai-ee9c4bd79843-lab-tls/leaf.pem"\nkeyFile = "/traefik/loomai-ee9c4bd79843-lab-tls/leaf-key.pem"\n');
  assert(!JSON.stringify(location.model).includes('certResolver'));
  assert.throws(()=>proxyCertificateLocation({...proxy,Mounts:[]},'ee9c4bd79843'));
  assert.throws(()=>proxyCertificateLocation({...proxy,Config:{...proxy.Config,User:'1000'}},'ee9c4bd79843'));
});

test('CONNECT policy pins actual destination to owned loopback and rejects escaping authorities',()=>{
  for(const host of ['api.'+suffix,'runtime.'+suffix,'apps.'+suffix,'first.apps.'+suffix])
    for(const port of [80,443])assert.deepEqual(connectTarget(host+':'+port,policy),{host:'127.0.0.1',port});
  assert.deepEqual(connectTarget('127.0.0.1:19881',policy),{host:'127.0.0.1',port:19881});
  for(const authority of ['evil.test:443','127.0.0.1:2375','127.0.0.1:19800','runtime.'+suffix+':8088',
    'a.nested.apps.'+suffix+':443','a.apps.'+suffix+'.evil:443','user@api.'+suffix+':443','api.'+suffix+'.:443',
    suffix+':443','api.'+suffix+':0443','[::1]:443','api.'+suffix+':443/','a_.apps.'+suffix+':443'])assert.throws(()=>connectTarget(authority,policy),authority);
});

test('CONNECT server denies foreign hosts without opening a bridge and forwards opaque bytes for owned hosts',async t=>{
  const calls=[];
  const proxy=connectProxy(policy,port=>{
    calls.push(port);const stream=new PassThrough();return {ready:Promise.resolve(),input:stream,output:stream,close:()=>stream.destroy()};
  });
  await new Promise(resolve=>proxy.server.listen(0,'127.0.0.1',resolve));t.after(()=>proxy.stop());
  const exchange=(authority,payload='')=>new Promise((resolve,reject)=>{
    const socket=connect({host:'127.0.0.1',port:proxy.server.address().port});let response='';
    socket.setTimeout(2000,()=>socket.destroy(Error('Test proxy timed out')));socket.on('error',reject);
    socket.on('connect',()=>socket.write('CONNECT '+authority+' HTTP/1.1\r\nHost: '+authority+'\r\n\r\n'+payload));
    socket.on('data',data=>{response+=data.toString();if(response.includes('403 Forbidden')||response.includes(payload)&&response.includes('200 Connection Established')){socket.destroy();resolve(response);}});
  });
  assert.match(await exchange('foreign.test:443'),/403 Forbidden/);assert.deepEqual(calls,[]);
  assert.match(await exchange('first.apps.'+suffix+':443','opaque-client-bytes'),/opaque-client-bytes/);
  assert.deepEqual(calls,[443]);
});
