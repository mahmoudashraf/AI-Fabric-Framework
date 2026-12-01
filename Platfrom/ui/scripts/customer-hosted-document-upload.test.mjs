import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

test('upload uses the selected Brain/target/release, bounded file payload, idempotency and cancellation', async () => {
  const text = await readFile(new URL('../src/api/platformApi.ts', import.meta.url), 'utf8')
  const parsed = ts.createSourceFile('api.ts', text, ts.ScriptTarget.Latest, true)
  const names = ['targetReleasePath', 'documentOperationsPath', 'fetchCustomerHostedUploadStatus', 'uploadCustomerHostedDocument']
  const code = parsed.statements.filter(node => ts.isFunctionDeclaration(node) && names.includes(node.name?.text)).map(node => node.getText(parsed)).join('\n')
  const calls = [], api = {}
  new Function('request', 'exports', ts.transpileModule(code, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS } }).outputText)(
    async (...args) => { calls.push(args); return {} }, api)
  const target = { deploymentId: 'brain/a', targetProfileId: 'target/b', releaseId: 'release/c' }
  const signal = new AbortController().signal
  await api.fetchCustomerHostedUploadStatus(target, signal)
  await api.uploadCustomerHostedDocument(target, { datasetId: 'docs', filename: 'policy.txt', contentBase64: 'YWJj' }, 'upload-once', signal)
  assert.deepEqual(calls.map(([path]) => path), Array(2).fill('/api/deployments/brain%2Fa/targets/target%2Fb/releases/release%2Fc/document-knowledge/uploads'))
  assert.ok(calls.every(([, init]) => init.signal === signal))
  assert.equal(calls[1][1].headers['Idempotency-Key'], 'upload-once')
  assert.equal(JSON.parse(calls[1][1].body).filename, 'policy.txt')
  assert.throws(() => api.fetchCustomerHostedUploadStatus({ ...target, releaseId: '' }), /target release/)
})

test('customer-hosted files are isolated from hosted storage and never auto-approved or auto-indexed', async () => {
  const source = await readFile(new URL('../src/components/documents/CustomerHostedDocumentUpload.tsx', import.meta.url), 'utf8')
  assert.match(source, /customer-hosted-document-upload/)
  assert.match(source, /session\?\.actorId, session\?\.customerId, session\?\.role/)
  assert.match(source, /controller\.current\?\.abort\(\)/)
  assert.match(source, /captured === scope\.current/)
  assert.match(source, /file\.size > status\.data\.maxBytes/)
  assert.match(source, /not indexed yet/)
  assert.doesNotMatch(source, /indexDocumentSource|registerDocumentSource|localStorage|sessionStorage/)
  const page = await readFile(new URL('../src/pages/DocumentKnowledgePage.tsx', import.meta.url), 'utf8')
  assert.match(page, /customerHosted[\s\S]*\? <CustomerHostedDocumentUpload/)
  assert.match(page, /customerHosted \? Boolean\(targetQuery\.data\?\.publicDocumentAudience\)/)
})
