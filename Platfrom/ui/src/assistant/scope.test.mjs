import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const source = await readFile(new URL('./scope.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 } })
const { brainAssistantScope, brainPageAssistantScope, operation, scopeIdentity, sessionScopeForPage } = await import(`data:text/javascript;base64,${Buffer.from(outputText).toString('base64')}`)
const root = '/smart-brains/brain-37'
test('managed editing shares one Brain session but sends the current page as a hint', () => {
  const api = brainAssistantScope(root + '/capabilities/action%3Aread', '', 'brain-37')
  const responses = brainAssistantScope(root + '/responses', '', 'brain-37')
  const managed = page => sessionScopeForPage(page, true, false)
  assert.equal(scopeIdentity(managed(api)), scopeIdentity(managed(responses)))
  assert.equal(managed(api).task, 'BRAIN_SETUP')
  assert.deepEqual(managed(api).editorContext, api.editorContext)
  assert.notDeepEqual(managed(api).editorContext, managed(responses).editorContext)
  assert.notEqual(scopeIdentity(managed(api)), scopeIdentity(managed({ ...api, resourceId: 'other' })))
  assert.equal(sessionScopeForPage(api, true, true), api)
  assert.equal(sessionScopeForPage(api, false, false), api)
  for (const page of [brainPageAssistantScope(root + '/action-reviews', '', 'brain-37'),
    { ...api, task: 'DOCUMENT_PREPARATION' }, { ...api, resourceKind: 'PRIVATE_DATA_PLUGIN' }]) {
    assert.equal(managed(page), page)
  }
})

const expected = {
  '': 'BRAIN_SETUP', '/': 'BRAIN_SETUP', '/capabilities': 'ACTIONS', '/capabilities/actions': 'ACTIONS',
  '/capabilities/action%3Aread': 'ACTIONS', '/capabilities/install%3Aplugin%3Aaction%3Aread': 'ACTIONS',
  '/knowledge': 'KNOWLEDGE', '/knowledge/documents': 'KNOWLEDGE', '/knowledge/sources/source-1': 'KNOWLEDGE',
  '/knowledge/storage': 'KNOWLEDGE', '/knowledge/discover': 'KNOWLEDGE', '/knowledge/proof': 'KNOWLEDGE', '/knowledge/retention': 'KNOWLEDGE',
  '/knowledge/connections': 'KNOWLEDGE', '/knowledge/connections/source-1': 'KNOWLEDGE', '/knowledge/live-data': 'KNOWLEDGE', '/knowledge/search': 'SEARCH',
  '/responses': 'BEHAVIOUR', '/responses/instructions': 'BEHAVIOUR', '/responses/advanced': 'BEHAVIOUR', '/responses/execution': 'BEHAVIOUR',
  '/models': 'MODELS', '/human-support': 'HUMAN_SUPPORT', '/action-reviews': 'KIT',
  '/human-support/specialists': 'SPECIALISTS', '/advanced/providers': 'MODELS', '/advanced/configuration': 'KIT',
}
const contexts = {
  '/capabilities/action%3Aread': { section: 'ACTIONS', selectedDefinitionIds: ['read'] },
  '/capabilities/install%3Aplugin%3Aaction%3Aread': { section: 'ACTIONS', selectedDefinitionIds: ['install:plugin:action:read'] },
  '/knowledge/documents': { section: 'DOCUMENTS' }, '/knowledge/sources/source-1': { section: 'DOCUMENTS', selectedDefinitionIds: ['source-1'] },
  '/knowledge/storage': { section: 'STORAGE' }, '/knowledge/discover': { section: 'DOCUMENTS' }, '/knowledge/proof': { section: 'DOCUMENTS' }, '/knowledge/retention': { section: 'DOCUMENTS' },
  '/knowledge/connections': { section: 'LIVE_DATA' }, '/knowledge/connections/source-1': { section: 'LIVE_DATA', selectedDefinitionIds: ['source-1'] },
  '/knowledge/live-data': { section: 'LIVE_DATA' }, '/knowledge/search': { section: 'SEARCH' },
  '/responses/instructions': { section: 'INSTRUCTIONS' }, '/responses/advanced': { section: 'INSTRUCTIONS' }, '/action-reviews': { section: 'ACTION_REVIEWS' },
}
for (const [path, task] of Object.entries(expected)) test(`route ${path || '/'} binds ${task}`, () => {
  assert.deepEqual(brainAssistantScope(root + path, '?targetProfileId=production&query=change+models', 'brain-37'), { resourceKind: 'DEPLOYMENT_DRAFT', resourceId: 'brain-37', task, editorContext: contexts[path] ?? { section: task } })
})
test('same-task subpages refresh context without changing formal session identity', () => {
  for (const [from, to] of [['/responses', '/responses/instructions'], ['/knowledge/documents', '/knowledge/storage'], ['/knowledge/documents', '/knowledge/connections']]) {
    const before = brainAssistantScope(root + from, '', 'brain-37'), after = brainAssistantScope(root + to, '', 'brain-37')
    assert.equal(scopeIdentity(before), scopeIdentity(after))
    assert.notEqual(before.editorContext.section, after.editorContext.section)
  }
})
test('search preparation has its own task identity, without changing response-model sessions', () => {
  assert.equal(brainAssistantScope(root + '/knowledge/search', '', 'brain-37').task, 'SEARCH')
  assert.notEqual(scopeIdentity(brainAssistantScope(root + '/knowledge/search', '', 'brain-37')),
    scopeIdentity(brainAssistantScope(root + '/models', '', 'brain-37')))
})
test('live source pages use Knowledge authority, endpoint connection editors retain Connections authority', () => {
  assert.equal(brainAssistantScope(root + '/knowledge/connections/source-1', '', 'brain-37').task, 'KNOWLEDGE')
  const route = brainAssistantScope(root + '/capabilities/action%3Aread', '?view=connection', 'brain-37')
  assert.equal(route.task, 'CONNECTIONS'); assert.equal(route.editorContext.section, 'CONNECTIONS')
})
test('definition hints come only from formal selections, with bounded exact identifiers', () => {
  const route = brainAssistantScope(root + '/models', '?selectedDefinitionIds=forged&section=SEARCH', 'brain-37')
  assert.deepEqual(route.editorContext, { section: 'MODELS' })
  assert.deepEqual(brainAssistantScope(root + '/capabilities/' + encodeURIComponent('action:' + 'x'.repeat(257)), '', 'brain-37').editorContext, { section: 'ACTIONS' })
  assert.equal(brainAssistantScope(root + '/knowledge/sources/%ZZ', '', 'brain-37'), null)
})
test('formal connection and specialist selectors bind their tasks', () => {
  assert.equal(brainAssistantScope(root + '/capabilities', '?view=connection', 'brain-37').task, 'CONNECTIONS')
  assert.equal(brainAssistantScope(root + '/capabilities/action%3Aread', '?view=connection', 'brain-37').task, 'CONNECTIONS')
  assert.equal(brainAssistantScope(root + '/human-support/specialists', '', 'brain-37').task, 'SPECIALISTS')
  assert.equal(brainAssistantScope(root + '/advanced/configuration', '?panel=specialists', 'brain-37').task, 'KIT', 'No invented specialist selector on provider JSON')
})
test('operational routes have no writable assistant task', () => {
  for (const path of ['/try', '/channels', '/updates', '/advanced/runtime', '/advanced/recovery', '/advanced/diagnostics', '/capabilities/add', '/capabilities/unknown', '/capabilities/action%3Aread/extra', '/knowledge/sources/id/extra', '/unknown', '/responses/unknown']) assert.equal(brainAssistantScope(root + path, '', 'brain-37'), null, path)
  assert.equal(brainAssistantScope('/smart-brains/other/models', '', 'brain-37'), null)
  assert.equal(brainAssistantScope('/smart-brains/brain-37-suffix/models', '', 'brain-37'), null)
  assert.equal(brainAssistantScope('/smart-brains//models', '', ''), null)
})
test('every valid Brain page offers assistance, with guidance only outside supported editors', () => {
  for (const path of ['/try', '/channels', '/updates', '/tasks', '/secrets', '/advanced/runtime', '/advanced/recovery', '/advanced/diagnostics']) {
    assert.deepEqual(brainPageAssistantScope(root + path, '', 'brain-37'), {
      resourceKind: 'DEPLOYMENT_DRAFT', resourceId: 'brain-37', task: 'KIT', editorContext: { section: 'KIT' },
    })
  }
  assert.equal(brainPageAssistantScope(root + '/models', '', 'brain-37').task, 'MODELS')
  assert.equal(brainPageAssistantScope(root + '/capabilities', '?view=mcp&mcp=connection-1', 'brain-37').task, 'ACTIONS')
  for (const path of ['/kits/brain-37', '/smart-brains/other/models', '/smart-brains/brain-37-suffix/models']) assert.equal(brainPageAssistantScope(path, '', 'brain-37'), null)
  assert.equal(brainPageAssistantScope('/smart-brains//models', '', ''), null)
})
test('task and resource identity are unaffected by natural language parameters', () => {
  assert.equal(brainAssistantScope(root + '/responses', '?query=configure+models&task=MODELS', 'brain-37').task, 'BEHAVIOUR')
  assert.equal(scopeIdentity({ resourceKind: 'PRIVATE_DATA_PLUGIN', resourceId: 'plugin-1', task: 'DATA_PLUGIN' }), 'PRIVATE_DATA_PLUGIN:plugin-1:DATA_PLUGIN')
})
test('operations require server-issued IDs and preserve source pointers', () => {
  assert.equal(operation({ method: 'GET', path: '/items' }), null)
  assert.deepEqual(operation({ id: 'read', method: 'GET', path: '/items', summary: 'Read items', sourcePointer: '/paths/~1items/get' }), { id: 'read', label: 'GET /items Read items', pointer: '/paths/~1items/get' })
})
