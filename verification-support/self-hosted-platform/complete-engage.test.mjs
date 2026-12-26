import assert from 'node:assert/strict';
import test from 'node:test';
import {qualificationSources} from './complete-engage.mjs';
test('public qualification is limited to one approved source and version while private policy is unchanged',()=>{
  const config={contractVersion:'KNOWLEDGE_SOURCE_CONFIG_V1',sources:[{id:'document-knowledge',enabled:true,adapterType:'deployment-private-vector',
    datasetRef:'document-knowledge',filters:{datasetId:'document-knowledge',knowledgeSourceHandleRef:'owned'},
    authModes:['PRIVATE_RUNTIME_BACKEND_MEDIATED'],marketplaceManaged:true}]};
  const result=qualificationSources(config,'doc-'+'a'.repeat(32),1);
  assert.deepEqual(result.sources[0],config.sources[0]);
  assert.deepEqual(result.sources[1].authModes,['PLATFORM_PROXY_SESSION']);
  assert.deepEqual(result.sources[2].filters,{...config.sources[0].filters,_aiDocumentSourceId:'doc-'+'a'.repeat(32),_aiDocumentSourceVersion:1});
  assert.deepEqual(result.sources[2].authModes,['PUBLIC_RUNTIME_ANONYMOUS']);
  assert.equal(config.sources.length,1);
  assert.throws(()=>qualificationSources(config,'unknown',1));
  assert.throws(()=>qualificationSources(config,'doc-'+'a'.repeat(32),0));
});
