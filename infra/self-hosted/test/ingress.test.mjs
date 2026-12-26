import test from 'node:test';
import assert from 'node:assert/strict';
import {proxyModel} from '../ingress.mjs';

const base={identity:{installationId:'ee9c4bd7-9843-4a33-af1f-25012ec5bdc5'},network:'coolify',suffix:'172-19-0-2.sslip.io',certificateResolver:'letsencrypt',
  config:{profiles:[],apiUrl:'https://api.company.test',consoleUrl:'https://console.company.test'}};
test('core routes join only the exact native destination and use a unique private API alias',()=>{
  const result=proxyModel(base);assert.deepEqual(result.model.networks,{proxy:{external:true,name:'coolify'}});
  assert.match(result.alias,/^loomai-platform-api-[a-f0-9]{12}$/);
  assert.deepEqual(result.model.services.api.networks.proxy.aliases,[result.alias]);
  assert.equal(result.model.services.api.labels['traefik.docker.network'],'coolify');
  assert(!result.model.services.api.ports);assert(!result.model.services.console.ports);
});
test('HTTPS origins generate native TLS, certificate-resolver and HTTP redirect labels',()=>{
  const {model}=proxyModel(base),labels=model.services.api.labels;
  assert(Object.entries(labels).some(([k,v])=>k.endsWith('.tls.certresolver') && v==='letsencrypt'));
  assert(Object.entries(labels).some(([k,v])=>k.endsWith('.redirectscheme.scheme') && v==='https'));
  assert(Object.entries(labels).some(([k,v])=>k.endsWith('.rule') && v==='Host(`api.company.test`)'));
});
test('isolated HTTP lab uses actual server domain routes without requesting certificates',()=>{
  const {model,origins}=proxyModel({...base,config:{...base.config,isolatedLab:true}});
  assert.equal(origins.api,'http://api.172-19-0-2.sslip.io');
  assert(!Object.keys(model.services.api.labels).some(k=>k.includes('.tls')));
});
test('optional Engage routes its actual service port and approved origin',()=>{
  const {model}=proxyModel({...base,config:{...base.config,profiles:['engage'],engageUrl:'https://engage.company.test'}});
  assert(Object.entries(model.services.engage.labels).some(([k,v])=>k.endsWith('.loadbalancer.server.port') && v==='8080'));
});
test('refuses ambiguous core hostnames and untrusted Docker network syntax',()=>{
  assert.throws(()=>proxyModel({...base,network:'coolify,other'}));
  assert.throws(()=>proxyModel({...base,config:{...base.config,consoleUrl:base.config.apiUrl}}));
});
