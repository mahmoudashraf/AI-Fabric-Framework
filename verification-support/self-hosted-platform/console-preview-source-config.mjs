import assert from 'node:assert/strict';

// A draft-only source permission: authenticated owner preview, not anonymous publication.
export function consolePreviewKnowledgeSourceConfig(config, sourceId = 'document-knowledge') {
  assert.ok(config?.contractVersion === 'KNOWLEDGE_SOURCE_CONFIG_V1' && Array.isArray(config.sources),
    'Use the actual current draft knowledge-source contract');
  const patched = structuredClone(config);
  const matches = patched.sources.filter(source => source.id === sourceId);
  assert.equal(matches.length, 1, 'One exact existing document source is required');
  const source = matches[0];
  assert.ok(source.enabled === true && source.adapterType === 'deployment-private-vector'
    && source.entityType === 'document' && source.datasetRef === sourceId && source.filters?.datasetId === sourceId,
  'Preserve the enabled owned document dataset and its existing filters');
  assert.ok(Array.isArray(source.authModes) && source.authModes.includes('PRIVATE_RUNTIME_BACKEND_MEDIATED'),
    'An explicit existing private-backend source permission is required');
  if (!source.authModes.includes('PLATFORM_PROXY_SESSION')) source.authModes.push('PLATFORM_PROXY_SESSION');
  return patched;
}
