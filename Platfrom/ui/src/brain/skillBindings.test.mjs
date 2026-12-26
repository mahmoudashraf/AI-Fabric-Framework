import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const code = ts.transpileModule(await readFile(new URL('./skillBindings.ts', import.meta.url), 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 },
}).outputText
const skills = {}
new Function('exports', code)(skills)
const task = { targetKind: 'TASK', target: 'journey-plan', name: 'remediation-planning', version: '0.1.0', digest: 'a'.repeat(64) }
test('external worker authorization cannot be supplied by a skill pin', () => {
  const legacy = { ...task, targetKind: 'WORKER_PHASE', target: 'PERFORMANCE' }
  assert.throws(() => skills.readSkillBindings({ skillBindings: [legacy] }), /incomplete/)
  assert.equal(skills.skillOptions([{ ...legacy, publisher: 'App', description: 'test' }]), undefined)
})
test('managed task updates preserve external specialists without carrying compiled state', () => {
  const profiles = [{ id: 'review', execution: 'EXTERNAL', external: { revision: 1 } }]
  const saved = skills.withSkillBindings({ workflowAssistance: { profiles, contentHash: 'old', compiled: {} } }, 'TASK', [task])
  assert.deepEqual(saved.workflowAssistance, { profiles })
  assert.deepEqual(saved.skillBindings, [task])
  assert.throws(() => skills.readSkillBindings({ skillBindings: [task, task] }), /conflicting/)
})
