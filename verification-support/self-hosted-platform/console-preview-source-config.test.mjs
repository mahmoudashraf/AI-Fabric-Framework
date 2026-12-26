import assert from 'node:assert/strict';
import test from 'node:test';
import {consolePreviewKnowledgeSourceConfig} from './console-preview-source-config.mjs';

const config = () => ({contractVersion: 'KNOWLEDGE_SOURCE_CONFIG_V1', sources: [{id: 'document-knowledge',
  enabled: true, type: 'deployment-private-vector', adapterType: 'deployment-private-vector', entityType: 'document',
  datasetRef: 'document-knowledge', handleRef: 'documents/{deploymentId}/document-knowledge', marketplaceManaged: true,
  filters: {datasetId: 'document-knowledge', knowledgeSourceHandleRef: 'documents/{deploymentId}/document-knowledge'},
  authModes: ['PRIVATE_RUNTIME_BACKEND_MEDIATED', 'PUBLIC_RUNTIME_AUTHENTICATED']}]});

test('adds only authenticated Console preview to the exact current source without mutating its input', () => {
  const original = config(), before = structuredClone(original), expected = config();
  expected.sources[0].authModes.push('PLATFORM_PROXY_SESSION');
  const actual = consolePreviewKnowledgeSourceConfig(original);
  assert.deepEqual(actual, expected);
  assert.deepEqual(original, before);
  assert.equal(actual.sources[0].authModes.includes('PUBLIC_RUNTIME_ANONYMOUS'), false);
});

test('repeated draft preparation does not duplicate proxy permission or change other sources', () => {
  const original = config(); original.sources.push({id: 'unrelated-source', enabled: false, filters: {keep: 'unchanged'}});
  const once = consolePreviewKnowledgeSourceConfig(original);
  assert.deepEqual(consolePreviewKnowledgeSourceConfig(once), once);
  assert.deepEqual(once.sources[1], original.sources[1]);
});

test('rejects ambiguous missing disabled or differently scoped source configuration', () => {
  for (const mutate of [c => { c.sources = []; }, c => { c.sources.push(structuredClone(c.sources[0])); },
    c => { c.sources[0].enabled = false; }, c => { c.sources[0].datasetRef = 'foreign'; },
    c => { c.sources[0].filters.datasetId = 'foreign'; }, c => { c.sources[0].adapterType = 'shared-index'; },
    c => { c.sources[0].authModes = []; }]) {
    const actual = config(); mutate(actual);
    assert.throws(() => consolePreviewKnowledgeSourceConfig(actual));
  }
});
