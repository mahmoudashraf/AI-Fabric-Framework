import test from 'node:test';
import assert from 'node:assert/strict';
import {registrationRequest} from '../provisioner.mjs';
import {release} from '../lib.mjs';

const observed=Object.freeze({baseUrl:'http://coolify:8080',projectUuid:'unit-project',serverUuid:'unit-server',destinationUuid:'unit-destination',
  stagingEnvironmentUuid:'unit-staging',productionEnvironmentUuid:'unit-production',apiVersionPinned:'4.7.9',forceHttps:false});
test('production registration sends the exact forceHttps field and pinned database image',()=>{
  const result=registrationRequest({mode:'server'},observed);
  assert.equal(result.forceHttps,true);assert.equal(result.runtimeDatabaseImage,release.images.postgres);
  assert(!('runtimeDomainForce' in result));assert.equal(observed.forceHttps,false);
  for(const [key,value] of Object.entries(observed))if(key!=='forceHttps')assert.equal(result[key],value,key);
});
test('embedded eligibility is explicit, independent of previous native observations',()=>{
  assert.equal(registrationRequest({}, {...observed,allowEmbeddedConnector:true}).allowEmbeddedConnector,false);
  assert.equal(registrationRequest({allowEmbeddedConnector:true},observed).allowEmbeddedConnector,true);
});
test('isolated lab stays explicitly HTTP without configured private TLS',()=>{
  assert.equal(registrationRequest({mode:'server',isolatedLab:true},observed).forceHttps,false);
});
test('explicit private TLS enables the exact HTTPS registration field only in server mode',()=>{
  assert.equal(registrationRequest({mode:'server',isolatedLab:true},observed,{labTlsEnabled:true}).forceHttps,true);
  assert.equal(registrationRequest({mode:'lab'},observed,{labTlsEnabled:true}).forceHttps,false);
});
test('separate worker debug lab does not acquire production HTTPS policy',()=>{
  assert.equal(registrationRequest({mode:'lab'},observed).forceHttps,false);
});
